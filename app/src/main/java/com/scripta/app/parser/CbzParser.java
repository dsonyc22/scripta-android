package com.scripta.app.parser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Pure Java CBZ (Comic Book ZIP) parser with natural numeric page ordering (e.g. page2 < page10).
 */
public class CbzParser {

    public static List<String> listImageEntries(File cbzFile) throws Exception {
        List<String> pages = new ArrayList<>();
        try (ZipFile zip = new ZipFile(cbzFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.isDirectory()) continue;
                String name = e.getName();
                if (name.startsWith("__MACOSX") || name.contains("/.")) continue;
                String lower = name.toLowerCase();
                if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                        || lower.endsWith(".png") || lower.endsWith(".webp")
                        || lower.endsWith(".gif") || lower.endsWith(".bmp")) {
                    pages.add(name);
                }
            }
        }
        Collections.sort(pages, NATURAL_COMPARATOR);
        return pages;
    }

    public static byte[] readPageBytes(File cbzFile, String entryName) throws Exception {
        try (ZipFile zip = new ZipFile(cbzFile)) {
            ZipEntry e = zip.getEntry(entryName);
            if (e == null) return null;
            try (InputStream in = zip.getInputStream(e);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
                return bos.toByteArray();
            }
        }
    }

    public static final Comparator<String> NATURAL_COMPARATOR = (a, b) -> {
        int ia = 0, ib = 0;
        int na = a.length(), nb = b.length();
        while (ia < na && ib < nb) {
            char ca = a.charAt(ia);
            char cb = b.charAt(ib);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int sa = ia, sb = ib;
                while (ia < na && Character.isDigit(a.charAt(ia))) ia++;
                while (ib < nb && Character.isDigit(b.charAt(ib))) ib++;
                String numA = a.substring(sa, ia).replaceFirst("^0+", "");
                String numB = b.substring(sb, ib).replaceFirst("^0+", "");
                if (numA.length() != numB.length()) {
                    return Integer.compare(numA.length(), numB.length());
                }
                int cmp = numA.compareTo(numB);
                if (cmp != 0) return cmp;
            } else {
                int cmp = Character.compare(Character.toLowerCase(ca), Character.toLowerCase(cb));
                if (cmp != 0) return cmp;
                ia++;
                ib++;
            }
        }
        return Integer.compare(na - ia, nb - ib);
    };
}
