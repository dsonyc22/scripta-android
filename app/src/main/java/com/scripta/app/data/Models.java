package com.scripta.app.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Core domain models for Scripta: books, notes, bookmarks, highlights, and vector ink strokes.
 */
public final class Models {

    private Models() {}

    public enum DocumentFormat {
        PDF("PDF", 0xFFC6433A),
        EPUB("EPUB", 0xFF2E7D5B),
        MD("MD", 0xFF3D5A80),
        TXT("TXT", 0xFF6B705C),
        DOCX("DOCX", 0xFF2B579A),
        CBZ("CBZ", 0xFF9C4D8B);

        public final String label;
        public final int badgeColor;

        DocumentFormat(String label, int badgeColor) {
            this.label = label;
            this.badgeColor = badgeColor;
        }

        public static DocumentFormat fromFilename(String name) {
            if (name == null) return TXT;
            String lower = name.toLowerCase();
            if (lower.endsWith(".pdf")) return PDF;
            if (lower.endsWith(".epub")) return EPUB;
            if (lower.endsWith(".md") || lower.endsWith(".markdown")) return MD;
            if (lower.endsWith(".docx")) return DOCX;
            if (lower.endsWith(".cbz") || lower.endsWith(".zip")) return CBZ;
            return TXT;
        }

        public static DocumentFormat fromString(String value) {
            if (value == null) return TXT;
            try {
                return valueOf(value.toUpperCase());
            } catch (IllegalArgumentException e) {
                return TXT;
            }
        }
    }

    public enum PaperStyle {
        RULED("Rayado"),
        GRID("Cuadrícula"),
        DOTTED("Puntos"),
        BLANK("Blanco");

        public final String label;

        PaperStyle(String label) {
            this.label = label;
        }

        public static PaperStyle fromString(String value) {
            if (value == null) return RULED;
            try {
                return valueOf(value.toUpperCase());
            } catch (IllegalArgumentException e) {
                return RULED;
            }
        }
    }

    public enum ReaderTheme {
        LIGHT("Claro", "#FFFDF7", "#1F1E1C", "#2E4C6D", "#EAE4D7"),
        SEPIA("Sepia", "#F4ECD8", "#3B2F23", "#8B4513", "#E3D6B8"),
        DARK("Oscuro", "#181A1E", "#E5E2DC", "#8CB4E0", "#2A2E36");

        public final String label;
        public final String bgHex;
        public final String textHex;
        public final String accentHex;
        public final String borderHex;

        ReaderTheme(String label, String bgHex, String textHex, String accentHex, String borderHex) {
            this.label = label;
            this.bgHex = bgHex;
            this.textHex = textHex;
            this.accentHex = accentHex;
            this.borderHex = borderHex;
        }
    }

    public static class Book {
        public long id;
        public String title;
        public String author;
        public DocumentFormat format;
        public String filePath;
        public String coverPath;
        public int currentPosition; // Page index (PDF/CBZ) or chapter index (EPUB)
        public int scrollOffset;    // Scroll Y offset in WebView
        public int totalUnits;      // Total pages or chapters
        public long lastOpenedAt;
        public long createdAt;

        public String getProgressText() {
            if (totalUnits <= 0) return format.label;
            int displayPos = Math.min(totalUnits, currentPosition + 1);
            int pct = Math.min(100, Math.max(0, (int) Math.round((displayPos * 100.0) / totalUnits)));
            return displayPos + " / " + totalUnits + " (" + pct + "%)";
        }
    }

    public static class Note {
        public long id;
        public long bookId; // 0 if standalone note
        public String title;
        public String content;
        public String strokesJson;
        public String pageRef;
        public PaperStyle paperStyle = PaperStyle.RULED;
        public long createdAt;
        public long updatedAt;
    }

    public static class Bookmark {
        public long id;
        public long bookId;
        public int positionIndex;
        public int scrollOffset;
        public String label;
        public String excerpt;
        public long createdAt;
    }

    public static class Highlight {
        public long id;
        public long bookId;
        public int chapterOrPage;
        public String selectedText;
        public String colorHex;
        public String noteText;
        public long createdAt;
    }

    public static class InkPoint {
        public float x;
        public float y;
        public float pressure;
        public long timestamp;

        public InkPoint(float x, float y, float pressure, long timestamp) {
            this.x = x;
            this.y = y;
            this.pressure = pressure;
            this.timestamp = timestamp;
        }
    }

    public static class InkStroke {
        public int color;
        public float strokeWidth;
        public boolean isHighlighter;
        public List<InkPoint> points = new ArrayList<>();

        public InkStroke(int color, float strokeWidth, boolean isHighlighter) {
            this.color = color;
            this.strokeWidth = strokeWidth;
            this.isHighlighter = isHighlighter;
        }
    }

    public static String strokesToJson(List<InkStroke> strokes) {
        if (strokes == null || strokes.isEmpty()) return "[]";
        try {
            JSONArray arr = new JSONArray();
            for (InkStroke s : strokes) {
                JSONObject obj = new JSONObject();
                obj.put("c", s.color);
                obj.put("w", s.strokeWidth);
                obj.put("h", s.isHighlighter);
                JSONArray pts = new JSONArray();
                for (InkPoint p : s.points) {
                    JSONArray pt = new JSONArray();
                    pt.put(Math.round(p.x * 10.0) / 10.0);
                    pt.put(Math.round(p.y * 10.0) / 10.0);
                    pt.put(Math.round(p.pressure * 100.0) / 100.0);
                    pts.put(pt);
                }
                obj.put("p", pts);
                arr.put(obj);
            }
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    public static List<InkStroke> strokesFromJson(String json) {
        List<InkStroke> list = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                int color = obj.optInt("c", 0xFF1F1E1C);
                float width = (float) obj.optDouble("w", 4.0);
                boolean hl = obj.optBoolean("h", false);
                InkStroke stroke = new InkStroke(color, width, hl);
                JSONArray pts = obj.optJSONArray("p");
                if (pts != null) {
                    for (int j = 0; j < pts.length(); j++) {
                        JSONArray pt = pts.getJSONArray(j);
                        float x = (float) pt.optDouble(0, 0);
                        float y = (float) pt.optDouble(1, 0);
                        float pr = (float) pt.optDouble(2, 0.5);
                        stroke.points.add(new InkPoint(x, y, pr, 0L));
                    }
                }
                if (!stroke.points.isEmpty()) {
                    list.add(stroke);
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }
}
