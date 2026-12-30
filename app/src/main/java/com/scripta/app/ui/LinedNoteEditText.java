package com.scripta.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.text.Layout;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.EditText;

import com.scripta.app.data.Models;

import java.util.ArrayList;
import java.util.List;

/**
 * Custom ruled/grid/dotted/blank notebook EditText that:
 * - Draws paper lines aligned with text baseline ("renglones")
 * - Renders saved freehand vector drawings directly inside its own Canvas so NO overlay view
 *   needs to sit on top of EditText during text or handwriting input (unblocking Android 14+
 *   native Stylus Handwriting, Samsung S Pen to Text, and Gboard Handwriting).
 */
public class LinedNoteEditText extends EditText {

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint marginPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeLinePaint = new Paint();
    private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect lineBounds = new Rect();

    private Models.PaperStyle paperStyle = Models.PaperStyle.RULED;
    private boolean highlightActiveLine = true;
    private boolean drawEmbeddedStrokes = true;
    private final List<Models.InkStroke> embeddedStrokes = new ArrayList<>();

    public LinedNoteEditText(Context context) {
        super(context);
        setGravity(Gravity.TOP | Gravity.START);
        setBackgroundColor(0x00000000);
        setTextColor(0xFF1F1E1C);
        setHintTextColor(0xFF9A948A);
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        setLineSpacing(UiUtils.dp(context, 10), 1.0f);

        int padLeft = UiUtils.dp(context, 44);
        int padRight = UiUtils.dp(context, 18);
        int padTop = UiUtils.dp(context, 14);
        int padBottom = UiUtils.dp(context, 140);
        setPadding(padLeft, padTop, padRight, padBottom);

        linePaint.setColor(0xFFDDD6C7);
        linePaint.setStrokeWidth(UiUtils.dp(context, 1));

        marginPaint.setColor(0xFFE7B6AA);
        marginPaint.setStrokeWidth(UiUtils.dp(context, 1.3f));

        activeLinePaint.setColor(0x14C45D3E);
        activeLinePaint.setStyle(Paint.Style.FILL);

        inkPaint.setStyle(Paint.Style.STROKE);
        inkPaint.setStrokeCap(Paint.Cap.ROUND);
        inkPaint.setStrokeJoin(Paint.Join.ROUND);

        if (Build.VERSION.SDK_INT >= 34) {
            setAutoHandwritingEnabled(true);
        }
    }

    public void setPaperStyle(Models.PaperStyle style) {
        this.paperStyle = style != null ? style : Models.PaperStyle.RULED;
        int padLeft = this.paperStyle == Models.PaperStyle.RULED
                ? UiUtils.dp(getContext(), 44)
                : UiUtils.dp(getContext(), 20);
        setPadding(padLeft, getPaddingTop(), getPaddingRight(), getPaddingBottom());
        invalidate();
    }

    public Models.PaperStyle getPaperStyle() {
        return paperStyle;
    }

    public void setHighlightActiveLine(boolean highlight) {
        this.highlightActiveLine = highlight;
        invalidate();
    }

    public void setSystemStylusEnabled(boolean enabled) {
        if (Build.VERSION.SDK_INT >= 34) {
            setAutoHandwritingEnabled(enabled);
        }
    }

    public void setEmbeddedStrokes(List<Models.InkStroke> strokes) {
        embeddedStrokes.clear();
        if (strokes != null) embeddedStrokes.addAll(strokes);
        invalidate();
    }

    public void setDrawEmbeddedStrokes(boolean show) {
        this.drawEmbeddedStrokes = show;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = Math.max(getHeight(), getScrollY() + getHeight());
        int lineHeight = Math.max(UiUtils.dp(getContext(), 28), getLineHeight());

        canvas.drawColor(0xFFFFFDF7);

        if (paperStyle == Models.PaperStyle.RULED) {
            if (highlightActiveLine) {
                Layout layout = getLayout();
                if (layout != null) {
                    int sel = Math.max(0, getSelectionStart());
                    int lineIdx = layout.getLineForOffset(Math.min(sel, getText().length()));
                    layout.getLineBounds(lineIdx, lineBounds);
                    float top = lineBounds.top + getPaddingTop() - UiUtils.dp(getContext(), 2);
                    float bot = lineBounds.bottom + getPaddingTop();
                    canvas.drawRect(0, top, width, bot, activeLinePaint);
                }
            }

            int firstBaseline = getBaseline();
            if (firstBaseline <= 0) firstBaseline = getPaddingTop() + lineHeight;
            int y = firstBaseline + UiUtils.dp(getContext(), 4);
            while (y < height + lineHeight * 8) {
                canvas.drawLine(0, y, width, y, linePaint);
                y += lineHeight;
            }

            float marginX = UiUtils.dp(getContext(), 36);
            canvas.drawLine(marginX, 0, marginX, height + lineHeight * 8, marginPaint);

        } else if (paperStyle == Models.PaperStyle.GRID) {
            int step = lineHeight;
            for (int y = getPaddingTop(); y < height + step * 8; y += step) {
                canvas.drawLine(0, y, width, y, linePaint);
            }
            for (int x = step; x < width; x += step) {
                canvas.drawLine(x, 0, x, height + step * 8, linePaint);
            }
        } else if (paperStyle == Models.PaperStyle.DOTTED) {
            int step = lineHeight;
            float r = UiUtils.dp(getContext(), 1.3f);
            for (int y = getPaddingTop(); y < height + step * 8; y += step) {
                for (int x = step / 2; x < width; x += step) {
                    canvas.drawCircle(x, y, r, linePaint);
                }
            }
        }

        // Draw saved freehand drawings directly on the page when overlay is hidden
        if (drawEmbeddedStrokes && !embeddedStrokes.isEmpty()) {
            for (Models.InkStroke s : embeddedStrokes) {
                drawStroke(canvas, s);
            }
        }

        super.onDraw(canvas);
    }

    private void drawStroke(Canvas canvas, Models.InkStroke s) {
        if (s.points == null || s.points.isEmpty()) return;
        inkPaint.setColor(s.color);
        inkPaint.setAlpha(s.isHighlighter ? 105 : 235);
        inkPaint.setStrokeWidth(s.strokeWidth);
        if (s.points.size() == 1) {
            Models.InkPoint p = s.points.get(0);
            canvas.drawPoint(p.x, p.y, inkPaint);
            return;
        }
        Path path = new Path();
        Models.InkPoint p0 = s.points.get(0);
        path.moveTo(p0.x, p0.y);
        for (int i = 1; i < s.points.size(); i++) {
            Models.InkPoint prev = s.points.get(i - 1);
            Models.InkPoint cur = s.points.get(i);
            path.quadTo(prev.x, prev.y, (prev.x + cur.x) * 0.5f, (prev.y + cur.y) * 0.5f);
        }
        Models.InkPoint last = s.points.get(s.points.size() - 1);
        path.lineTo(last.x, last.y);
        canvas.drawPath(path, inkPaint);
    }
}
