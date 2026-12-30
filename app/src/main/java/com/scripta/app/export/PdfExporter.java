package com.scripta.app.export;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import com.scripta.app.data.Models;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Exports a Scripta Note to a multi-page A4 PDF including ruled paper lines,
 * typed text content, linked book metadata, and freehand vector ink drawings.
 */
public final class PdfExporter {

    private static final int PAGE_W = 595; // A4 @ 72dpi
    private static final int PAGE_H = 842;
    private static final int MARGIN_X = 48;
    private static final int MARGIN_TOP = 54;
    private static final int MARGIN_BOTTOM = 48;

    private PdfExporter() {}

    public static void writeToStream(OutputStream out, Models.Note note, Models.Book linkedBook) throws Exception {
        PdfDocument doc = new PdfDocument();
        try {
            TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            titlePaint.setColor(0xFF2E4C6D);
            titlePaint.setTextSize(19f);
            titlePaint.setFakeBoldText(true);

            TextPaint metaPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            metaPaint.setColor(0xFF625E57);
            metaPaint.setTextSize(10.5f);

            TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            bodyPaint.setColor(0xFF1F1E1C);
            bodyPaint.setTextSize(12.5f);

            Paint rulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            rulePaint.setColor(0xFFE3DDD0);
            rulePaint.setStrokeWidth(0.7f);

            Paint marginPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            marginPaint.setColor(0xFFE9BDB3);
            marginPaint.setStrokeWidth(0.9f);

            String title = note.title != null && !note.title.trim().isEmpty() ? note.title : "Nota sin título";
            String content = note.content != null ? note.content : "";
            int textWidth = PAGE_W - MARGIN_X * 2;

            StaticLayout fullLayout = StaticLayout.Builder
                    .obtain(content, 0, content.length(), bodyPaint, textWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(6f, 1.0f)
                    .build();

            int totalLines = fullLayout.getLineCount();
            int currentLine = 0;
            int pageNum = 1;

            do {
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create();
                PdfDocument.Page page = doc.startPage(info);
                Canvas canvas = page.getCanvas();

                // Warm paper background
                canvas.drawColor(0xFFFFFDF7);
                drawPaperBackground(canvas, note.paperStyle, rulePaint, marginPaint);

                float y = MARGIN_TOP;
                if (pageNum == 1) {
                    canvas.drawText(title, MARGIN_X, y, titlePaint);
                    y += 18f;
                    SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault());
                    String meta = "Scripta • " + sdf.format(new Date());
                    if (linkedBook != null) meta += " • " + linkedBook.title;
                    canvas.drawText(meta, MARGIN_X, y, metaPaint);
                    y += 22f;
                }

                // Draw lines of text fitting on this page
                while (currentLine < totalLines) {
                    int lineH = fullLayout.getLineBottom(currentLine) - fullLayout.getLineTop(currentLine);
                    if (y + lineH > PAGE_H - MARGIN_BOTTOM) break;
                    int start = fullLayout.getLineStart(currentLine);
                    int end = fullLayout.getLineEnd(currentLine);
                    String lineStr = content.substring(start, end).replace("\n", "");
                    canvas.drawText(lineStr, MARGIN_X, y + lineH * 0.78f, bodyPaint);
                    y += lineH;
                    currentLine++;
                }

                // Footer page number
                canvas.drawText("Página " + pageNum, PAGE_W - MARGIN_X - 48, PAGE_H - 22, metaPaint);
                doc.finishPage(page);
                pageNum++;
            } while (currentLine < totalLines);

            // If user drew freehand vector strokes, append a dedicated crisp Sketch page (or overlay on page 2)
            List<Models.InkStroke> strokes = Models.strokesFromJson(note.strokesJson);
            if (!strokes.isEmpty()) {
                renderStrokesPage(doc, strokes, note.paperStyle, rulePaint, marginPaint, metaPaint, pageNum);
            }

            doc.writeTo(out);
            out.flush();
        } finally {
            doc.close();
        }
    }

    private static void drawPaperBackground(Canvas canvas, Models.PaperStyle style, Paint rulePaint, Paint marginPaint) {
        if (style == Models.PaperStyle.RULED) {
            for (int y = MARGIN_TOP + 16; y < PAGE_H - MARGIN_BOTTOM; y += 22) {
                canvas.drawLine(0, y, PAGE_W, y, rulePaint);
            }
            canvas.drawLine(MARGIN_X - 10, 0, MARGIN_X - 10, PAGE_H, marginPaint);
        } else if (style == Models.PaperStyle.GRID) {
            for (int y = MARGIN_TOP; y < PAGE_H - MARGIN_BOTTOM; y += 22) {
                canvas.drawLine(0, y, PAGE_W, y, rulePaint);
            }
            for (int x = 22; x < PAGE_W; x += 22) {
                canvas.drawLine(x, 0, x, PAGE_H, rulePaint);
            }
        } else if (style == Models.PaperStyle.DOTTED) {
            for (int y = MARGIN_TOP; y < PAGE_H - MARGIN_BOTTOM; y += 22) {
                for (int x = 22; x < PAGE_W; x += 22) {
                    canvas.drawCircle(x, y, 0.9f, rulePaint);
                }
            }
        }
    }

    private static void renderStrokesPage(
            PdfDocument doc,
            List<Models.InkStroke> strokes,
            Models.PaperStyle style,
            Paint rulePaint,
            Paint marginPaint,
            TextPaint metaPaint,
            int pageNum) {

        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (Models.InkStroke s : strokes) {
            for (Models.InkPoint p : s.points) {
                if (p.x < minX) minX = p.x;
                if (p.y < minY) minY = p.y;
                if (p.x > maxX) maxX = p.x;
                if (p.y > maxY) maxY = p.y;
            }
        }
        float bw = Math.max(1f, maxX - minX);
        float bh = Math.max(1f, maxY - minY);
        float availW = PAGE_W - MARGIN_X * 2f;
        float availH = PAGE_H - MARGIN_TOP - MARGIN_BOTTOM - 30f;
        float scale = Math.min(availW / bw, availH / bh);
        scale = Math.min(scale, 0.85f);

        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create();
        PdfDocument.Page page = doc.startPage(info);
        Canvas canvas = page.getCanvas();
        canvas.drawColor(0xFFFFFDF7);
        drawPaperBackground(canvas, style, rulePaint, marginPaint);
        canvas.drawText("Dibujos y esquemas a mano", MARGIN_X, MARGIN_TOP - 10, metaPaint);

        Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        inkPaint.setStyle(Paint.Style.STROKE);
        inkPaint.setStrokeCap(Paint.Cap.ROUND);
        inkPaint.setStrokeJoin(Paint.Join.ROUND);

        for (Models.InkStroke s : strokes) {
            if (s.points.isEmpty()) continue;
            inkPaint.setColor(s.color);
            inkPaint.setAlpha(s.isHighlighter ? 105 : 240);
            inkPaint.setStrokeWidth(Math.max(1.2f, s.strokeWidth * scale));
            Path path = new Path();
            Models.InkPoint p0 = s.points.get(0);
            path.moveTo(MARGIN_X + (p0.x - minX) * scale, MARGIN_TOP + 12 + (p0.y - minY) * scale);
            for (int i = 1; i < s.points.size(); i++) {
                Models.InkPoint pt = s.points.get(i);
                path.lineTo(MARGIN_X + (pt.x - minX) * scale, MARGIN_TOP + 12 + (pt.y - minY) * scale);
            }
            canvas.drawPath(path, inkPaint);
        }

        canvas.drawText("Página " + pageNum, PAGE_W - MARGIN_X - 48, PAGE_H - 22, metaPaint);
        doc.finishPage(page);
    }
}
