package com.scripta.app.parser;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Pure Java DOCX (OpenXML) parser converting paragraphs, headings, bold/italic/underline runs,
 * bullet/numbered lists, tables, and embedded images into clean HTML for the reader.
 */
public class DocxParser {

    public static class DocxResult {
        public String title;
        public String bodyHtml;
    }

    public static DocxResult parseToHtml(File docxFile, File mediaOutDir) throws Exception {
        DocxResult res = new DocxResult();
        StringBuilder html = new StringBuilder();

        try (ZipFile zip = new ZipFile(docxFile)) {
            // 1. Optional core.xml title
            ZipEntry coreEntry = zip.getEntry("docProps/core.xml");
            if (coreEntry != null) {
                try {
                    Document coreDoc = parseXml(zip.getInputStream(coreEntry));
                    NodeList titles = coreDoc.getElementsByTagName("dc:title");
                    if (titles.getLength() > 0) {
                        String t = titles.item(0).getTextContent();
                        if (t != null && !t.trim().isEmpty()) res.title = t.trim();
                    }
                } catch (Exception ignored) {
                }
            }

            // 2. Relationships (for embedded images)
            Map<String, String> relIdToTarget = new HashMap<>();
            ZipEntry relsEntry = zip.getEntry("word/_rels/document.xml.rels");
            if (relsEntry != null) {
                try {
                    Document relsDoc = parseXml(zip.getInputStream(relsEntry));
                    NodeList rels = relsDoc.getElementsByTagName("Relationship");
                    for (int i = 0; i < rels.getLength(); i++) {
                        Element r = (Element) rels.item(i);
                        relIdToTarget.put(r.getAttribute("Id"), r.getAttribute("Target"));
                    }
                } catch (Exception ignored) {
                }
            }

            // 3. Extract media if directory provided
            if (mediaOutDir != null) {
                if (!mediaOutDir.exists()) mediaOutDir.mkdirs();
                for (String target : relIdToTarget.values()) {
                    if (target != null && target.startsWith("media/")) {
                        ZipEntry imgEntry = zip.getEntry("word/" + target);
                        if (imgEntry != null) {
                            File outFile = new File(mediaOutDir, new File(target).getName());
                            if (!outFile.exists()) {
                                copyStream(zip.getInputStream(imgEntry), outFile);
                            }
                        }
                    }
                }
            }

            // 4. Parse word/document.xml
            ZipEntry docEntry = zip.getEntry("word/document.xml");
            if (docEntry == null) {
                throw new IllegalArgumentException("Archivo DOCX inválido: falta word/document.xml");
            }
            Document doc = parseXml(zip.getInputStream(docEntry));
            NodeList bodyNodes = doc.getElementsByTagName("w:body");
            if (bodyNodes.getLength() == 0) {
                res.bodyHtml = "<p>Documento vacío.</p>";
                return res;
            }

            Node body = bodyNodes.item(0);
            NodeList children = body.getChildNodes();
            boolean inList = false;

            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                String tag = n.getNodeName();

                if ("w:p".equals(tag)) {
                    Element p = (Element) n;
                    boolean isListItem = hasChildTag(p, "w:numPr");
                    if (isListItem && !inList) {
                        inList = true;
                        html.append("<ul>\n");
                    } else if (!isListItem && inList) {
                        inList = false;
                        html.append("</ul>\n");
                    }
                    String pHtml = renderParagraph(p, relIdToTarget, mediaOutDir, isListItem);
                    html.append(pHtml);
                } else if ("w:tbl".equals(tag)) {
                    if (inList) {
                        inList = false;
                        html.append("</ul>\n");
                    }
                    html.append(renderTable((Element) n, relIdToTarget, mediaOutDir));
                }
            }
            if (inList) html.append("</ul>\n");
        }

        res.bodyHtml = html.toString();
        return res;
    }

    private static String renderParagraph(
            Element p,
            Map<String, String> rels,
            File mediaDir,
            boolean asListItem) {

        String style = "";
        NodeList pStyle = p.getElementsByTagName("w:pStyle");
        if (pStyle.getLength() > 0) {
            style = ((Element) pStyle.item(0)).getAttribute("w:val");
        }

        StringBuilder inner = new StringBuilder();
        NodeList children = p.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            if ("w:r".equals(child.getNodeName())) {
                inner.append(renderRun((Element) child, rels, mediaDir));
            } else if ("w:hyperlink".equals(child.getNodeName())) {
                NodeList runs = ((Element) child).getElementsByTagName("w:r");
                for (int r = 0; r < runs.getLength(); r++) {
                    inner.append(renderRun((Element) runs.item(r), rels, mediaDir));
                }
            }
        }

        String content = inner.toString().trim();
        if (content.isEmpty()) return "";

        if (asListItem) {
            return "<li>" + content + "</li>\n";
        }
        String lower = style.toLowerCase();
        if (lower.equals("title") || lower.equals("heading1") || lower.equals("titulo1") || lower.equals("título1")) {
            return "<h1>" + content + "</h1>\n";
        } else if (lower.equals("subtitle") || lower.equals("heading2") || lower.equals("titulo2") || lower.equals("título2")) {
            return "<h2>" + content + "</h2>\n";
        } else if (lower.startsWith("heading3") || lower.startsWith("titulo3") || lower.startsWith("título3")) {
            return "<h3>" + content + "</h3>\n";
        } else if (lower.startsWith("heading") || lower.startsWith("titulo") || lower.startsWith("título")) {
            return "<h4>" + content + "</h4>\n";
        }
        return "<p>" + content + "</p>\n";
    }

    private static String renderRun(Element run, Map<String, String> rels, File mediaDir) {
        boolean bold = false;
        boolean italic = false;
        boolean underline = false;

        NodeList rPrs = run.getElementsByTagName("w:rPr");
        if (rPrs.getLength() > 0) {
            Element rPr = (Element) rPrs.item(0);
            bold = hasEnabledFlag(rPr, "w:b");
            italic = hasEnabledFlag(rPr, "w:i");
            underline = hasEnabledFlag(rPr, "w:u");
        }

        StringBuilder sb = new StringBuilder();
        NodeList children = run.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            String name = n.getNodeName();
            if ("w:t".equals(name)) {
                sb.append(MarkdownRenderer.escapeHtml(n.getTextContent()));
            } else if ("w:tab".equals(name)) {
                sb.append("&emsp;");
            } else if ("w:br".equals(name)) {
                sb.append("<br/>");
            } else if ("w:drawing".equals(name) && mediaDir != null) {
                NodeList blips = ((Element) n).getElementsByTagName("a:blip");
                for (int b = 0; b < blips.getLength(); b++) {
                    String embedId = ((Element) blips.item(b)).getAttribute("r:embed");
                    String target = rels.get(embedId);
                    if (target != null) {
                        String fileName = new File(target).getName();
                        sb.append("<img src=\"file://").append(new File(mediaDir, fileName).getAbsolutePath()).append("\"/>");
                    }
                }
            }
        }

        String text = sb.toString();
        if (text.isEmpty()) return "";
        if (bold) text = "<strong>" + text + "</strong>";
        if (italic) text = "<em>" + text + "</em>";
        if (underline) text = "<u>" + text + "</u>";
        return text;
    }

    private static String renderTable(Element tbl, Map<String, String> rels, File mediaDir) {
        StringBuilder sb = new StringBuilder("<table>\n");
        NodeList rows = tbl.getElementsByTagName("w:tr");
        for (int r = 0; r < rows.getLength(); r++) {
            Element row = (Element) rows.item(r);
            sb.append("<tr>");
            NodeList cells = row.getElementsByTagName("w:tc");
            for (int c = 0; c < cells.getLength(); c++) {
                Element cell = (Element) cells.item(c);
                sb.append(r == 0 ? "<th>" : "<td>");
                NodeList paras = cell.getElementsByTagName("w:p");
                for (int p = 0; p < paras.getLength(); p++) {
                    sb.append(renderParagraph((Element) paras.item(p), rels, mediaDir, false));
                }
                sb.append(r == 0 ? "</th>" : "</td>");
            }
            sb.append("</tr>\n");
        }
        sb.append("</table>\n");
        return sb.toString();
    }

    private static boolean hasChildTag(Element parent, String tag) {
        return parent.getElementsByTagName(tag).getLength() > 0;
    }

    private static boolean hasEnabledFlag(Element rPr, String tag) {
        NodeList list = rPr.getElementsByTagName(tag);
        if (list.getLength() == 0) return false;
        String val = ((Element) list.item(0)).getAttribute("w:val");
        return !"false".equalsIgnoreCase(val) && !"0".equals(val) && !"none".equalsIgnoreCase(val);
    }

    private static Document parseXml(InputStream in) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(false);
        DocumentBuilder db = dbf.newDocumentBuilder();
        return db.parse(in);
    }

    private static void copyStream(InputStream in, File dest) throws Exception {
        try (InputStream is = in; FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[8192];
            int r;
            while ((r = is.read(buf)) != -1) out.write(buf, 0, r);
        }
    }
}
