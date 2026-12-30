package com.scripta.app.parser;

import com.scripta.app.data.Models;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java Markdown and plain-text to styled HTML renderer, plus unified HTML reader shell
 * with theme switching, typography controls, and JS highlight/quote support.
 */
public final class MarkdownRenderer {

    private MarkdownRenderer() {}

    public static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    public static String plainTextToHtml(String text) {
        if (text == null) return "<p></p>";
        String[] paragraphs = text.replace("\r\n", "\n").replace("\r", "\n").split("\n\n+");
        StringBuilder sb = new StringBuilder();
        for (String p : paragraphs) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty()) {
                sb.append("<p>").append(escapeHtml(trimmed).replace("\n", "<br/>")).append("</p>\n");
            }
        }
        return sb.toString();
    }

    public static String markdownToHtml(String markdown) {
        if (markdown == null) return "<p></p>";
        String[] lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split("\n");
        StringBuilder sb = new StringBuilder();
        boolean inCodeBlock = false;
        boolean inUl = false;
        boolean inOl = false;
        boolean inQuote = false;
        StringBuilder para = new StringBuilder();

        for (String rawLine : lines) {
            String line = rawLine;
            String trimmed = line.trim();

            if (trimmed.startsWith("```")) {
                flushPara(sb, para);
                inUl = closeList(sb, inUl, "ul");
                inOl = closeList(sb, inOl, "ol");
                inQuote = closeQuote(sb, inQuote);
                if (!inCodeBlock) {
                    inCodeBlock = true;
                    sb.append("<pre><code>");
                } else {
                    inCodeBlock = false;
                    sb.append("</code></pre>\n");
                }
                continue;
            }

            if (inCodeBlock) {
                sb.append(escapeHtml(line)).append("\n");
                continue;
            }

            if (trimmed.isEmpty()) {
                flushPara(sb, para);
                inUl = closeList(sb, inUl, "ul");
                inOl = closeList(sb, inOl, "ol");
                inQuote = closeQuote(sb, inQuote);
                continue;
            }

            // Horizontal rule
            if (trimmed.matches("^([-*_]\\s*){3,}$")) {
                flushPara(sb, para);
                inUl = closeList(sb, inUl, "ul");
                inOl = closeList(sb, inOl, "ol");
                inQuote = closeQuote(sb, inQuote);
                sb.append("<hr/>\n");
                continue;
            }

            // Headings
            Matcher hm = Pattern.compile("^(#{1,6})\\s+(.+)$").matcher(trimmed);
            if (hm.matches()) {
                flushPara(sb, para);
                inUl = closeList(sb, inUl, "ul");
                inOl = closeList(sb, inOl, "ol");
                inQuote = closeQuote(sb, inQuote);
                int level = hm.group(1).length();
                sb.append("<h").append(level).append(">")
                        .append(renderInline(hm.group(2)))
                        .append("</h").append(level).append(">\n");
                continue;
            }

            // Blockquote
            if (trimmed.startsWith(">")) {
                flushPara(sb, para);
                inUl = closeList(sb, inUl, "ul");
                inOl = closeList(sb, inOl, "ol");
                if (!inQuote) {
                    inQuote = true;
                    sb.append("<blockquote>");
                }
                String qText = trimmed.substring(1).trim();
                sb.append("<p>").append(renderInline(qText)).append("</p>");
                continue;
            } else {
                inQuote = closeQuote(sb, inQuote);
            }

            // Unordered list
            Matcher ulm = Pattern.compile("^[-*+]\\s+(.+)$").matcher(trimmed);
            if (ulm.matches()) {
                flushPara(sb, para);
                inOl = closeList(sb, inOl, "ol");
                if (!inUl) {
                    inUl = true;
                    sb.append("<ul>\n");
                }
                sb.append("<li>").append(renderInline(ulm.group(1))).append("</li>\n");
                continue;
            } else {
                inUl = closeList(sb, inUl, "ul");
            }

            // Ordered list
            Matcher olm = Pattern.compile("^\\d+\\.\\s+(.+)$").matcher(trimmed);
            if (olm.matches()) {
                flushPara(sb, para);
                inUl = closeList(sb, inUl, "ul");
                if (!inOl) {
                    inOl = true;
                    sb.append("<ol>\n");
                }
                sb.append("<li>").append(renderInline(olm.group(1))).append("</li>\n");
                continue;
            } else {
                inOl = closeList(sb, inOl, "ol");
            }

            if (para.length() > 0) para.append(" ");
            para.append(trimmed);
        }

        flushPara(sb, para);
        closeList(sb, inUl, "ul");
        closeList(sb, inOl, "ol");
        closeQuote(sb, inQuote);
        if (inCodeBlock) sb.append("</code></pre>\n");
        return sb.toString();
    }

    private static void flushPara(StringBuilder sb, StringBuilder para) {
        if (para.length() > 0) {
            sb.append("<p>").append(renderInline(para.toString())).append("</p>\n");
            para.setLength(0);
        }
    }

    private static boolean closeList(StringBuilder sb, boolean open, String tag) {
        if (open) sb.append("</").append(tag).append(">\n");
        return false;
    }

    private static boolean closeQuote(StringBuilder sb, boolean open) {
        if (open) sb.append("</blockquote>\n");
        return false;
    }

    static String renderInline(String text) {
        String s = escapeHtml(text);
        // Inline code
        s = s.replaceAll("`([^`]+)`", "<code>$1</code>");
        // Bold + italic
        s = s.replaceAll("\\*\\*\\*([^*]+)\\*\\*\\*", "<strong><em>$1</em></strong>");
        // Bold
        s = s.replaceAll("\\*\\*([^*]+)\\*\\*", "<strong>$1</strong>");
        s = s.replaceAll("__([^_]+)__", "<strong>$1</strong>");
        // Italic
        s = s.replaceAll("\\*([^*]+)\\*", "<em>$1</em>");
        s = s.replaceAll("_([^_]+)_", "<em>$1</em>");
        // Strikethrough
        s = s.replaceAll("~~([^~]+)~~", "<del>$1</del>");
        // Links [label](url)
        s = s.replaceAll("\\[([^\\]]+)\\]\\(([^)]+)\\)", "<a href=\"$2\">$1</a>");
        return s;
    }

    /**
     * Wraps HTML body (from EPUB, DOCX, Markdown, or TXT) into a responsive, themed reading view
     * with highlight restoration and selection-to-note JS bridge.
     */
    public static String wrapReaderHtml(
            String bodyHtml,
            Models.ReaderTheme theme,
            int fontSizePx,
            boolean serif,
            List<Models.Highlight> chapterHighlights) {

        String fontFamily = serif
                ? "Georgia, 'Noto Serif', serif"
                : "-apple-system, 'Roboto', sans-serif";

        StringBuilder hlScript = new StringBuilder();
        if (chapterHighlights != null && !chapterHighlights.isEmpty()) {
            hlScript.append("const savedHighlights = [");
            for (int i = 0; i < chapterHighlights.size(); i++) {
                Models.Highlight h = chapterHighlights.get(i);
                if (i > 0) hlScript.append(",");
                hlScript.append("{text:")
                        .append(jsQuote(h.selectedText))
                        .append(",color:")
                        .append(jsQuote(h.colorHex != null ? h.colorHex : "#FFF176"))
                        .append("}");
            }
            hlScript.append("];\n");
        } else {
            hlScript.append("const savedHighlights = [];\n");
        }

        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"/>"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=3.0\"/>"
                + "<style>"
                + "html, body { margin:0; padding:0; background:" + theme.bgHex + "; color:" + theme.textHex + "; "
                + "font-family:" + fontFamily + "; font-size:" + fontSizePx + "px; line-height:1.7; "
                + "-webkit-text-size-adjust:100%; }"
                + ".reader-container { max-width: 780px; margin: 0 auto; padding: 24px 22px 96px 22px; word-wrap:break-word; }"
                + "h1,h2,h3,h4,h5,h6 { color:" + theme.accentHex + "; line-height:1.3; margin-top:1.4em; margin-bottom:0.5em; }"
                + "p { margin: 0 0 1em 0; text-align: left; }"
                + "img { max-width: 100%; height: auto; border-radius: 6px; margin: 12px 0; }"
                + "blockquote { border-left: 4px solid " + theme.accentHex + "; margin: 1em 0; padding: 0.4em 1em; "
                + "background: rgba(128,128,128,0.08); border-radius: 0 8px 8px 0; }"
                + "pre { background: rgba(128,128,128,0.12); padding: 12px; border-radius: 8px; overflow-x:auto; font-size:0.88em; }"
                + "code { background: rgba(128,128,128,0.12); padding: 2px 5px; border-radius: 4px; font-family: monospace; font-size:0.9em; }"
                + "table { border-collapse: collapse; width: 100%; margin: 1em 0; }"
                + "th, td { border: 1px solid " + theme.borderHex + "; padding: 8px 10px; text-align:left; }"
                + "a { color:" + theme.accentHex + "; }"
                + "hr { border:none; border-top:1px solid " + theme.borderHex + "; margin:1.6em 0; }"
                + "mark.scripta-hl { padding: 1px 2px; border-radius: 3px; color: #1F1E1C; }"
                + "</style></head><body><div class=\"reader-container\" id=\"scripta-root\">"
                + bodyHtml
                + "</div><script>"
                + hlScript
                + "function applySavedHighlights() {"
                + "  if (!savedHighlights.length) return;"
                + "  const root = document.getElementById('scripta-root');"
                + "  savedHighlights.forEach(h => {"
                + "    if (!h.text || h.text.length < 2) return;"
                + "    highlightTextInNode(root, h.text, h.color);"
                + "  });"
                + "}"
                + "function highlightTextInNode(node, query, color) {"
                + "  const walker = document.createTreeWalker(node, NodeFilter.SHOW_TEXT, null, false);"
                + "  let cur;"
                + "  while ((cur = walker.nextNode())) {"
                + "    const idx = cur.nodeValue.indexOf(query);"
                + "    if (idx !== -1 && cur.parentNode && cur.parentNode.tagName !== 'MARK') {"
                + "      const range = document.createRange();"
                + "      range.setStart(cur, idx);"
                + "      range.setEnd(cur, idx + query.length);"
                + "      const mark = document.createElement('mark');"
                + "      mark.className = 'scripta-hl';"
                + "      mark.style.backgroundColor = color;"
                + "      try { range.surroundContents(mark); } catch(e) {}"
                + "      return;"
                + "    }"
                + "  }"
                + "}"
                + "function scriptaGetSelection() {"
                + "  const sel = window.getSelection();"
                + "  return sel ? sel.toString().trim() : '';"
                + "}"
                + "function scriptaHighlightSelection(color) {"
                + "  const sel = window.getSelection();"
                + "  if (!sel || sel.rangeCount === 0) return '';"
                + "  const text = sel.toString().trim();"
                + "  if (!text) return '';"
                + "  try {"
                + "    const range = sel.getRangeAt(0);"
                + "    const mark = document.createElement('mark');"
                + "    mark.className = 'scripta-hl';"
                + "    mark.style.backgroundColor = color;"
                + "    range.surroundContents(mark);"
                + "  } catch(e) {"
                + "    highlightTextInNode(document.getElementById('scripta-root'), text, color);"
                + "  }"
                + "  sel.removeAllRanges();"
                + "  return text;"
                + "}"
                + "window.addEventListener('load', applySavedHighlights);"
                + "</script></body></html>";
    }

    private static String jsQuote(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "")
                .replace("<", "\\u003c") + "\"";
    }
}
