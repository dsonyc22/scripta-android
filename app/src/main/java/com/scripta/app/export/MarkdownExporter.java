package com.scripta.app.export;

import com.scripta.app.data.Models;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Formats and exports a Note (plus optional linked book metadata and highlights) to clean Markdown (.md).
 */
public final class MarkdownExporter {

    private MarkdownExporter() {}

    public static String buildMarkdown(Models.Note note, Models.Book linkedBook, List<Models.Highlight> highlights) {
        StringBuilder sb = new StringBuilder();
        String title = note.title != null && !note.title.trim().isEmpty() ? note.title.trim() : "Nota sin título";
        sb.append("# ").append(title).append("\n\n");

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        sb.append("*Exportado desde Scripta — ").append(sdf.format(new Date())).append("*\n\n");

        if (linkedBook != null) {
            sb.append("**Libro vinculado:** ").append(linkedBook.title);
            if (linkedBook.author != null && !linkedBook.author.trim().isEmpty()) {
                sb.append(" — ").append(linkedBook.author);
            }
            sb.append(" (").append(linkedBook.format.label).append(")\n\n");
        }

        sb.append("---\n\n");
        if (note.content != null && !note.content.trim().isEmpty()) {
            sb.append(note.content.trim()).append("\n\n");
        }

        if (highlights != null && !highlights.isEmpty()) {
            sb.append("## Subrayados del libro\n\n");
            for (Models.Highlight h : highlights) {
                sb.append("> ").append(h.selectedText.replace("\n", "\n> ")).append("\n\n");
            }
        }
        return sb.toString();
    }

    public static void writeToStream(
            OutputStream out,
            Models.Note note,
            Models.Book linkedBook,
            List<Models.Highlight> highlights) throws Exception {
        String md = buildMarkdown(note, linkedBook, highlights);
        out.write(md.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
