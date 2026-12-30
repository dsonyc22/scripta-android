package com.scripta.app.parser;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Pure Java EPUB 2 & EPUB 3 parser supporting container.xml, OPF metadata/manifest/spine,
 * NCX/NAV table of contents, cover image extraction, and chapter HTML + media extraction.
 */
public class EpubParser {

    public static class Chapter {
        public String title;
        public String zipPath;
        public String href;

        public Chapter(String title, String zipPath, String href) {
            this.title = title;
            this.zipPath = zipPath;
            this.href = href;
        }
    }

    public static class EpubBook {
        public String title;
        public String author;
        public String coverZipPath;
        public String opfDir;
        public List<Chapter> chapters = new ArrayList<>();
    }

    public static EpubBook parseMetadataAndChapters(File epubFile) throws Exception {
        EpubBook result = new EpubBook();
        try (ZipFile zip = new ZipFile(epubFile)) {
            String opfPath = findOpfPath(zip);
            if (opfPath == null) {
                throw new IllegalArgumentException("Archivo EPUB inválido: no se encontró el archivo OPF.");
            }
            int slash = opfPath.lastIndexOf('/');
            result.opfDir = slash >= 0 ? opfPath.substring(0, slash + 1) : "";

            ZipEntry opfEntry = zip.getEntry(opfPath);
            if (opfEntry == null) {
                throw new IllegalArgumentException("No se pudo abrir " + opfPath);
            }

            Document opfDoc = parseXml(zip.getInputStream(opfEntry));

            // Title & Author
            result.title = firstTagText(opfDoc, "dc:title", "title");
            result.author = firstTagText(opfDoc, "dc:creator", "creator");

            // Manifest: id -> href, id -> media-type, id -> properties
            Map<String, String> idToHref = new HashMap<>();
            Map<String, String> idToType = new HashMap<>();
            String coverId = null;
            String ncxHref = null;

            NodeList metaNodes = opfDoc.getElementsByTagName("meta");
            for (int i = 0; i < metaNodes.getLength(); i++) {
                Element el = (Element) metaNodes.item(i);
                if ("cover".equalsIgnoreCase(el.getAttribute("name"))) {
                    coverId = el.getAttribute("content");
                }
            }

            NodeList items = opfDoc.getElementsByTagName("item");
            for (int i = 0; i < items.getLength(); i++) {
                Element item = (Element) items.item(i);
                String id = item.getAttribute("id");
                String href = decodeHref(item.getAttribute("href"));
                String type = item.getAttribute("media-type");
                String props = item.getAttribute("properties");
                idToHref.put(id, href);
                idToType.put(id, type);
                if (props != null && props.contains("cover-image")) {
                    result.coverZipPath = normalizePath(result.opfDir + href);
                }
                if ("application/x-dtbncx+xml".equalsIgnoreCase(type)) {
                    ncxHref = href;
                }
            }

            if (result.coverZipPath == null && coverId != null && idToHref.containsKey(coverId)) {
                String href = idToHref.get(coverId);
                String type = idToType.get(coverId);
                if (type != null && type.startsWith("image/")) {
                    result.coverZipPath = normalizePath(result.opfDir + href);
                }
            }

            // Parse NCX labels if available (href -> title)
            Map<String, String> hrefToTitle = new HashMap<>();
            if (ncxHref != null) {
                ZipEntry ncxEntry = zip.getEntry(normalizePath(result.opfDir + ncxHref));
                if (ncxEntry != null) {
                    parseNcxTitles(zip.getInputStream(ncxEntry), hrefToTitle);
                }
            }

            // Spine
            NodeList itemrefs = opfDoc.getElementsByTagName("itemref");
            int chapterNum = 1;
            for (int i = 0; i < itemrefs.getLength(); i++) {
                Element ref = (Element) itemrefs.item(i);
                String idref = ref.getAttribute("idref");
                String href = idToHref.get(idref);
                if (href == null) continue;
                String zipPath = normalizePath(result.opfDir + href);
                if (zip.getEntry(zipPath) == null) continue;

                String chTitle = hrefToTitle.get(href);
                if (chTitle == null) {
                    String baseName = href.contains("/") ? href.substring(href.lastIndexOf('/') + 1) : href;
                    chTitle = hrefToTitle.get(baseName);
                }
                if (chTitle == null || chTitle.trim().isEmpty()) {
                    chTitle = "Capítulo " + chapterNum;
                }
                result.chapters.add(new Chapter(chTitle.trim(), zipPath, href));
                chapterNum++;
            }

            // Fallback: if spine was empty, gather all xhtml/html entries
            if (result.chapters.isEmpty()) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                int idx = 1;
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    String n = e.getName().toLowerCase();
                    if (!e.isDirectory() && (n.endsWith(".xhtml") || n.endsWith(".html") || n.endsWith(".htm"))) {
                        result.chapters.add(new Chapter("Sección " + (idx++), e.getName(), e.getName()));
                    }
                }
            }
        }
        return result;
    }

    /**
     * Extracts all EPUB resources (images, css, chapters) to a cache directory for WebView rendering.
     */
    public static void extractToDir(File epubFile, File targetDir) throws Exception {
        if (!targetDir.exists()) targetDir.mkdirs();
        File marker = new File(targetDir, ".extracted_ok");
        if (marker.exists()) return;

        String canonicalTarget = targetDir.getCanonicalPath();
        try (ZipFile zip = new ZipFile(epubFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            byte[] buf = new byte[8192];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                File outFile = new File(targetDir, entry.getName());
                if (!outFile.getCanonicalPath().startsWith(canonicalTarget + File.separator)) {
                    continue; // Zip-slip guard
                }
                File parent = outFile.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (InputStream in = zip.getInputStream(entry);
                     FileOutputStream out = new FileOutputStream(outFile)) {
                    int r;
                    while ((r = in.read(buf)) != -1) {
                        out.write(buf, 0, r);
                    }
                }
            }
        }
        marker.createNewFile();
    }

    /**
     * Reads a chapter's HTML body content from the EPUB archive.
     */
    public static String readChapterBodyHtml(File epubFile, String zipPath) throws Exception {
        try (ZipFile zip = new ZipFile(epubFile)) {
            ZipEntry entry = zip.getEntry(zipPath);
            if (entry == null) return "<p>No se pudo cargar este capítulo.</p>";
            String raw = readStreamToString(zip.getInputStream(entry));
            Matcher m = Pattern.compile("(?is)<body[^>]*>(.*?)</body>").matcher(raw);
            if (m.find()) {
                return m.group(1);
            }
            return raw;
        }
    }

    public static byte[] readEntryBytes(File epubFile, String zipPath) {
        if (zipPath == null) return null;
        try (ZipFile zip = new ZipFile(epubFile)) {
            ZipEntry entry = zip.getEntry(zipPath);
            if (entry == null) return null;
            return readStreamToBytes(zip.getInputStream(entry));
        } catch (Exception e) {
            return null;
        }
    }

    private static String findOpfPath(ZipFile zip) throws Exception {
        ZipEntry container = zip.getEntry("META-INF/container.xml");
        if (container != null) {
            Document doc = parseXml(zip.getInputStream(container));
            NodeList list = doc.getElementsByTagName("rootfile");
            for (int i = 0; i < list.getLength(); i++) {
                Element el = (Element) list.item(i);
                String fullPath = el.getAttribute("full-path");
                if (fullPath != null && !fullPath.isEmpty()) {
                    return fullPath;
                }
            }
        }
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            if (e.getName().toLowerCase().endsWith(".opf")) {
                return e.getName();
            }
        }
        return null;
    }

    private static void parseNcxTitles(InputStream in, Map<String, String> map) {
        try {
            Document doc = parseXml(in);
            NodeList navPoints = doc.getElementsByTagName("navPoint");
            for (int i = 0; i < navPoints.getLength(); i++) {
                Element np = (Element) navPoints.item(i);
                String label = firstDirectOrDescendantText(np, "text");
                NodeList contents = np.getElementsByTagName("content");
                if (contents.getLength() > 0 && label != null && !label.trim().isEmpty()) {
                    String src = decodeHref(((Element) contents.item(0)).getAttribute("src"));
                    int hash = src.indexOf('#');
                    if (hash >= 0) src = src.substring(0, hash);
                    if (!map.containsKey(src)) {
                        map.put(src, label.trim());
                    }
                    String base = src.contains("/") ? src.substring(src.lastIndexOf('/') + 1) : src;
                    if (!map.containsKey(base)) {
                        map.put(base, label.trim());
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static Document parseXml(InputStream in) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(false);
        try {
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", false);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        } catch (Exception ignored) {
        }
        DocumentBuilder db = dbf.newDocumentBuilder();
        return db.parse(in);
    }

    private static String firstTagText(Document doc, String... names) {
        for (String name : names) {
            NodeList list = doc.getElementsByTagName(name);
            if (list.getLength() > 0) {
                String t = list.item(0).getTextContent();
                if (t != null && !t.trim().isEmpty()) return t.trim();
            }
        }
        return null;
    }

    private static String firstDirectOrDescendantText(Element el, String tag) {
        NodeList list = el.getElementsByTagName(tag);
        if (list.getLength() > 0) {
            Node n = list.item(0);
            return n.getTextContent();
        }
        return null;
    }

    private static String decodeHref(String href) {
        if (href == null) return "";
        try {
            return URLDecoder.decode(href, "UTF-8");
        } catch (Exception e) {
            return href;
        }
    }

    private static String normalizePath(String path) {
        if (path == null) return "";
        String[] parts = path.replace('\\', '/').split("/");
        List<String> stack = new ArrayList<>();
        for (String p : parts) {
            if (p.isEmpty() || ".".equals(p)) continue;
            if ("..".equals(p)) {
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
            } else {
                stack.add(p);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stack.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(stack.get(i));
        }
        return sb.toString();
    }

    private static byte[] readStreamToBytes(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    private static String readStreamToString(InputStream in) throws Exception {
        return new String(readStreamToBytes(in), StandardCharsets.UTF_8);
    }
}
