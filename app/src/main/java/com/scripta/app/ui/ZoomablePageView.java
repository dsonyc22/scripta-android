package com.scripta.app.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.scripta.app.data.Models;

import java.util.ArrayList;
import java.util.List;

/**
 * Smooth pinch-to-zoom, pan, color-theme-filtered page view for PDF and CBZ reading,
 * with built-in stylus/finger ink & highlighter annotation layer saved in normalized page coordinates.
 */
public class ZoomablePageView extends View {

    public interface AnnotationChangeListener {
        void onAnnotationsChanged(List<Models.InkStroke> strokes);
    }

    private Bitmap pageBitmap;
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pageRect = new RectF();

    private float scale = 1f;
    private float translateX = 0f;
    private float translateY = 0f;
    private float lastTouchX = 0f;
    private float lastTouchY = 0f;
    private boolean isDragging = false;

    private final ScaleGestureDetector scaleDetector;

    // Annotation mode (draw/highlight on top of PDF/CBZ pages)
    private boolean annotateMode = false;
    private int inkColor = 0x99FFF176; // Semi-transparent highlighter default
    private float inkWidth = 18f;
    private boolean inkIsHighlighter = true;
    private boolean eraserMode = false;

    private final List<Models.InkStroke> strokes = new ArrayList<>();
    private Models.InkStroke activeStroke = null;
    private AnnotationChangeListener annotationListener;

    public ZoomablePageView(Context context) {
        super(context);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                float newScale = Math.max(1f, Math.min(4.5f, scale * factor));
                float scaleChange = newScale / scale;
                float fx = detector.getFocusX() - getWidth() / 2f;
                float fy = detector.getFocusY() - getHeight() / 2f;
                translateX = fx - (fx - translateX) * scaleChange;
                translateY = fy - (fy - translateY) * scaleChange;
                scale = newScale;
                clampTranslation();
                invalidate();
                return true;
            }
        });
    }

    public void setAnnotationChangeListener(AnnotationChangeListener listener) {
        this.annotationListener = listener;
    }

    public void setPageBitmap(Bitmap bmp) {
        this.pageBitmap = bmp;
        resetZoom();
        invalidate();
    }

    public void setReaderTheme(Models.ReaderTheme theme) {
        if (theme == Models.ReaderTheme.DARK) {
            ColorMatrix invert = new ColorMatrix(new float[]{
                    -0.92f, 0, 0, 0, 240,
                    0, -0.92f, 0, 0, 240,
                    0, 0, -0.92f, 0, 240,
                    0, 0, 0, 1, 0
            });
            bitmapPaint.setColorFilter(new ColorMatrixColorFilter(invert));
            setBackgroundColor(0xFF181A1E);
        } else if (theme == Models.ReaderTheme.SEPIA) {
            ColorMatrix sepia = new ColorMatrix(new float[]{
                    0.96f, 0, 0, 0, 0,
                    0, 0.92f, 0, 0, 0,
                    0, 0, 0.82f, 0, 0,
                    0, 0, 0, 1, 0
            });
            bitmapPaint.setColorFilter(new ColorMatrixColorFilter(sepia));
            setBackgroundColor(0xFFEBE2CE);
        } else {
            bitmapPaint.setColorFilter(null);
            setBackgroundColor(0xFFEAE6DD);
        }
        invalidate();
    }

    public void setAnnotateMode(boolean enabled) {
        this.annotateMode = enabled;
    }

    public boolean isAnnotateMode() {
        return annotateMode;
    }

    public void setInkTool(int color, float width, boolean highlighter, boolean eraser) {
        this.inkColor = color;
        this.inkWidth = width;
        this.inkIsHighlighter = highlighter;
        this.eraserMode = eraser;
    }

    public void setStrokes(List<Models.InkStroke> loaded) {
        strokes.clear();
        if (loaded != null) strokes.addAll(loaded);
        invalidate();
    }

    public List<Models.InkStroke> getStrokes() {
        return strokes;
    }

    public void undoStroke() {
        if (!strokes.isEmpty()) {
            strokes.remove(strokes.size() - 1);
            notifyAnnotations();
            invalidate();
        }
    }

    public void resetZoom() {
        scale = 1f;
        translateX = 0f;
        translateY = 0f;
        invalidate();
    }

    private void computePageRect() {
        if (pageBitmap == null || getWidth() == 0 || getHeight() == 0) {
            pageRect.setEmpty();
            return;
        }
        float vw = getWidth() - 16f;
        float vh = getHeight() - 16f;
        float bw = pageBitmap.getWidth();
        float bh = pageBitmap.getHeight();
        float fit = Math.min(vw / bw, vh / bh);
        float dw = bw * fit * scale;
        float dh = bh * fit * scale;
        float cx = getWidth() / 2f + translateX;
        float cy = getHeight() / 2f + translateY;
        pageRect.set(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f);
    }

    private void clampTranslation() {
        if (scale <= 1.01f) {
            translateX = 0f;
            translateY = 0f;
            return;
        }
        float maxTx = getWidth() * (scale - 1f) * 0.65f;
        float maxTy = getHeight() * (scale - 1f) * 0.65f;
        translateX = Math.max(-maxTx, Math.min(maxTx, translateX));
        translateY = Math.max(-maxTy, Math.min(maxTy, translateY));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (pageBitmap == null || pageBitmap.isRecycled()) return;
        computePageRect();
        canvas.drawBitmap(pageBitmap, null, pageRect, bitmapPaint);

        // Draw saved + active strokes mapped from normalized [0..1] page coordinates
        for (Models.InkStroke s : strokes) {
            drawNormalizedStroke(canvas, s);
        }
        if (activeStroke != null) {
            drawNormalizedStroke(canvas, activeStroke);
        }
    }

    private void drawNormalizedStroke(Canvas canvas, Models.InkStroke s) {
        if (s.points.isEmpty() || pageRect.isEmpty()) return;
        strokePaint.setColor(s.color);
        strokePaint.setAlpha(s.isHighlighter ? 115 : 235);
        strokePaint.setStrokeWidth(s.strokeWidth * scale);

        if (s.points.size() == 1) {
            Models.InkPoint p = s.points.get(0);
            float sx = pageRect.left + p.x * pageRect.width();
            float sy = pageRect.top + p.y * pageRect.height();
            canvas.drawPoint(sx, sy, strokePaint);
            return;
        }
        Path path = new Path();
        Models.InkPoint p0 = s.points.get(0);
        path.moveTo(pageRect.left + p0.x * pageRect.width(), pageRect.top + p0.y * pageRect.height());
        for (int i = 1; i < s.points.size(); i++) {
            Models.InkPoint p = s.points.get(i);
            path.lineTo(pageRect.left + p.x * pageRect.width(), pageRect.top + p.y * pageRect.height());
        }
        canvas.drawPath(path, strokePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        computePageRect();
        boolean isStylus = event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS;

        if (annotateMode && (event.getPointerCount() == 1 || isStylus)) {
            if (!pageRect.isEmpty()) {
                float nx = (event.getX() - pageRect.left) / pageRect.width();
                float ny = (event.getY() - pageRect.top) / pageRect.height();
                if (eraserMode) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        eraseNear(nx, ny);
                    }
                    return true;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        activeStroke = new Models.InkStroke(inkColor, inkWidth, inkIsHighlighter);
                        activeStroke.points.add(new Models.InkPoint(nx, ny, event.getPressure(), event.getEventTime()));
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (activeStroke != null) {
                            activeStroke.points.add(new Models.InkPoint(nx, ny, event.getPressure(), event.getEventTime()));
                            invalidate();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (activeStroke != null && !activeStroke.points.isEmpty()) {
                            strokes.add(activeStroke);
                            activeStroke = null;
                            notifyAnnotations();
                            invalidate();
                        }
                        return true;
                }
            }
            return true;
        }

        // Pan & pinch-zoom mode
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastTouchX = event.getX();
                lastTouchY = event.getY();
                isDragging = true;
                break;
            case MotionEvent.ACTION_MOVE:
                if (isDragging && !scaleDetector.isInProgress() && scale > 1.02f) {
                    translateX += (event.getX() - lastTouchX);
                    translateY += (event.getY() - lastTouchY);
                    clampTranslation();
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();
                    invalidate();
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                isDragging = false;
                break;
        }
        return true;
    }

    private void eraseNear(float nx, float ny) {
        boolean removed = false;
        for (int i = strokes.size() - 1; i >= 0; i--) {
            Models.InkStroke s = strokes.get(i);
            for (Models.InkPoint p : s.points) {
                float dx = p.x - nx;
                float dy = p.y - ny;
                if (dx * dx + dy * dy < 0.0012f) {
                    strokes.remove(i);
                    removed = true;
                    break;
                }
            }
        }
        if (removed) {
            notifyAnnotations();
            invalidate();
        }
    }

    private void notifyAnnotations() {
        if (annotationListener != null) {
            annotationListener.onAnnotationsChanged(strokes);
        }
    }
}
