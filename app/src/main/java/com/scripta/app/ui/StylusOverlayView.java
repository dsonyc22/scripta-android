package com.scripta.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import com.scripta.app.data.Models;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen transparent ink canvas layered directly over the ruled notebook:
 * - HANDWRITING_TO_TEXT: Write anywhere directly on the full-screen ruled paper!
 *   Shows a floating live-preview pill at top-right, auto-commits after pause (default 900ms),
 *   and passes quick taps & 2-finger scrolls cleanly through to the notebook underneath.
 * - FREE_DRAW: Persistent multi-color vector drawings (pen, highlighter, eraser, undo/redo).
 * - PASSTHROUGH: Inactive (view hidden via GONE in text/system-stylus modes).
 */
public class StylusOverlayView extends View {

    public enum Mode {
        HANDWRITING_TO_TEXT,
        FREE_DRAW,
        PASSTHROUGH
    }

    public interface Listener {
        void onLiveHandwritingPreview(List<Models.InkStroke> currentStrokes);
        void onHandwritingReady(List<Models.InkStroke> capturedStrokes, float minY, float maxY);
        void onFreeDrawChanged(List<Models.InkStroke> persistentStrokes);
        void onQuickTapOnPaper(float x, float y);
    }

    private Mode mode = Mode.HANDWRITING_TO_TEXT;
    private boolean stylusOnlyPalmRejection = false;
    private long autoCommitDelayMs = 900L;
    private int scrollOffsetY = 0;

    // Free-draw tool settings
    private int drawColor = 0xFF1F354D;
    private float drawWidth = 4.5f;
    private boolean drawHighlighter = false;
    private boolean drawEraser = false;

    private final List<Models.InkStroke> freeDrawStrokes = new ArrayList<>();
    private final List<Models.InkStroke> redoStack = new ArrayList<>();
    private Models.InkStroke activeFreeStroke = null;

    // Live full-screen handwriting strokes
    private final List<Models.InkStroke> hwStrokes = new ArrayList<>();
    private Models.InkStroke activeHwStroke = null;
    private String livePreviewText = "";

    // Tap detection (so quick taps place cursor in the notebook without leaving stray dots)
    private float downX, downY;
    private long downTime;
    private float maxMoveDist;
    private final float tapSlopPx;

    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hwPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Listener listener;

    private final Runnable autoCommitRunnable = this::commitPendingHandwriting;

    public StylusOverlayView(Context context) {
        super(context);
        setBackgroundColor(0x00000000);
        tapSlopPx = UiUtils.dp(context, 10);

        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);

        hwPaint.setStyle(Paint.Style.STROKE);
        hwPaint.setStrokeCap(Paint.Cap.ROUND);
        hwPaint.setStrokeJoin(Paint.Join.ROUND);
        hwPaint.setColor(0xFFC45D3E); // Warm terracotta live ink before converting to typed text
        hwPaint.setStrokeWidth(UiUtils.dp(context, 3.2f));

        pillBgPaint.setColor(0xE62E4C6D);
        pillTextPaint.setColor(0xFFFFFFFF);
        pillTextPaint.setTextSize(UiUtils.dp(context, 14f));
        pillTextPaint.setFakeBoldText(true);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setMode(Mode mode) {
        if (this.mode == Mode.HANDWRITING_TO_TEXT && mode != Mode.HANDWRITING_TO_TEXT && !hwStrokes.isEmpty()) {
            commitPendingHandwriting();
        }
        this.mode = mode;
        invalidate();
    }

    public Mode getMode() {
        return mode;
    }

    public void setStylusOnlyPalmRejection(boolean enabled) {
        this.stylusOnlyPalmRejection = enabled;
    }

    public boolean isStylusOnlyPalmRejection() {
        return stylusOnlyPalmRejection;
    }

    public void setAutoCommitDelayMs(long delayMs) {
        this.autoCommitDelayMs = Math.max(450L, Math.min(2800L, delayMs));
    }

    public void setLivePreviewText(String text) {
        this.livePreviewText = text != null ? text : "";
        invalidate();
    }

    public void setScrollOffsetY(int scrollY) {
        if (this.scrollOffsetY != scrollY) {
            this.scrollOffsetY = scrollY;
            invalidate();
        }
    }

    public void setFreeDrawTool(int color, float width, boolean highlighter, boolean eraser) {
        this.drawColor = color;
        this.drawWidth = width;
        this.drawHighlighter = highlighter;
        this.drawEraser = eraser;
    }

    public void setFreeDrawStrokes(List<Models.InkStroke> loaded) {
        freeDrawStrokes.clear();
        redoStack.clear();
        if (loaded != null) freeDrawStrokes.addAll(loaded);
        invalidate();
    }

    public List<Models.InkStroke> getFreeDrawStrokes() {
        return freeDrawStrokes;
    }

    public void undoFreeDraw() {
        if (!freeDrawStrokes.isEmpty()) {
            redoStack.add(freeDrawStrokes.remove(freeDrawStrokes.size() - 1));
            if (listener != null) listener.onFreeDrawChanged(freeDrawStrokes);
            invalidate();
        }
    }

    public void redoFreeDraw() {
        if (!redoStack.isEmpty()) {
            freeDrawStrokes.add(redoStack.remove(redoStack.size() - 1));
            if (listener != null) listener.onFreeDrawChanged(freeDrawStrokes);
            invalidate();
        }
    }

    public void clearFreeDraw() {
        if (!freeDrawStrokes.isEmpty()) {
            freeDrawStrokes.clear();
            redoStack.clear();
            if (listener != null) listener.onFreeDrawChanged(freeDrawStrokes);
            invalidate();
        }
    }

    public void commitPendingHandwriting() {
        handler.removeCallbacks(autoCommitRunnable);
        if (hwStrokes.isEmpty()) return;
        List<Models.InkStroke> snapshot = new ArrayList<>(hwStrokes);
        float minY = Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (Models.InkStroke s : snapshot) {
            for (Models.InkPoint p : s.points) {
                if (p.y < minY) minY = p.y;
                if (p.y > maxY) maxY = p.y;
            }
        }
        hwStrokes.clear();
        activeHwStroke = null;
        livePreviewText = "";
        invalidate();
        if (listener != null) {
            listener.onHandwritingReady(snapshot, minY, maxY);
        }
    }

    public void cancelPendingHandwriting() {
        handler.removeCallbacks(autoCommitRunnable);
        hwStrokes.clear();
        activeHwStroke = null;
        livePreviewText = "";
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        // 1. In FREE_DRAW mode, render saved + active vector drawings shifted by scroll
        if (mode == Mode.FREE_DRAW) {
            canvas.save();
            canvas.translate(0, -scrollOffsetY);
            for (Models.InkStroke s : freeDrawStrokes) {
                renderStroke(canvas, s, drawPaint);
            }
            if (activeFreeStroke != null) {
                renderStroke(canvas, activeFreeStroke, drawPaint);
            }
            canvas.restore();
        }

        // 2. Render live full-screen handwriting strokes before conversion
        for (Models.InkStroke s : hwStrokes) {
            renderStroke(canvas, s, hwPaint);
        }
        if (activeHwStroke != null) {
            renderStroke(canvas, activeHwStroke, hwPaint);
        }

        // 3. Compact floating live preview pill at bottom-right (never overlaps top lines!)
        if (!livePreviewText.isEmpty() && (!hwStrokes.isEmpty() || activeHwStroke != null)) {
            String label = "→ " + livePreviewText;
            float tw = pillTextPaint.measureText(label);
            float padX = UiUtils.dp(getContext(), 12);
            float margin = UiUtils.dp(getContext(), 14);
            float right = getWidth() - margin;
            float left = Math.max(margin, right - tw - padX * 2);
            float bot = getHeight() - UiUtils.dp(getContext(), 18);
            float top = bot - UiUtils.dp(getContext(), 28);
            canvas.drawRoundRect(left, top, right, bot, UiUtils.dp(getContext(), 14), UiUtils.dp(getContext(), 14), pillBgPaint);
            canvas.drawText(label, left + padX, bot - UiUtils.dp(getContext(), 8), pillTextPaint);
        }
    }

    private void renderStroke(Canvas canvas, Models.InkStroke s, Paint p) {
        if (s.points.isEmpty()) return;
        if (p == drawPaint) {
            p.setColor(s.color);
            p.setAlpha(s.isHighlighter ? 105 : 240);
            p.setStrokeWidth(s.strokeWidth);
        }
        if (s.points.size() == 1) {
            Models.InkPoint pt = s.points.get(0);
            canvas.drawPoint(pt.x, pt.y, p);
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
        canvas.drawPath(path, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (mode == Mode.PASSTHROUGH) return false;

        int toolType = event.getToolType(0);
        boolean isStylus = (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER);
        if (stylusOnlyPalmRejection && !isStylus) {
            return false;
        }

        // Two-finger gesture passes through so user can scroll the full-screen notebook
        if (event.getPointerCount() > 1) {
            activeHwStroke = null;
            return false;
        }

        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }

        if (mode == Mode.HANDWRITING_TO_TEXT) {
            return handleHandwritingTouch(event);
        } else {
            return handleFreeDrawTouch(event, toolType == MotionEvent.TOOL_TYPE_ERASER);
        }
    }

    private boolean handleHandwritingTouch(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        float pr = event.getPressure();
        long t = event.getEventTime();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                handler.removeCallbacks(autoCommitRunnable);
                downX = x;
                downY = y;
                downTime = t;
                maxMoveDist = 0f;
                activeHwStroke = new Models.InkStroke(0xFFC45D3E, hwPaint.getStrokeWidth(), false);
                activeHwStroke.points.add(new Models.InkPoint(x, y, pr, t));
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (activeHwStroke != null) {
                    float d = (float) Math.hypot(x - downX, y - downY);
                    if (d > maxMoveDist) maxMoveDist = d;
                    int hist = event.getHistorySize();
                    for (int h = 0; h < hist; h++) {
                        activeHwStroke.points.add(new Models.InkPoint(
                                event.getHistoricalX(h), event.getHistoricalY(h),
                                event.getHistoricalPressure(h), event.getHistoricalEventTime(h)));
                    }
                    activeHwStroke.points.add(new Models.InkPoint(x, y, pr, t));
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (activeHwStroke != null) {
                    boolean isQuickTap = hwStrokes.isEmpty()
                            && maxMoveDist < tapSlopPx
                            && (t - downTime) < 220L;
                    if (isQuickTap) {
                        // Quick tap on empty canvas moves cursor on the notebook page!
                        activeHwStroke = null;
                        invalidate();
                        if (listener != null) listener.onQuickTapOnPaper(x, y);
                        return true;
                    }
                    if (!activeHwStroke.points.isEmpty()) {
                        hwStrokes.add(activeHwStroke);
                        activeHwStroke = null;
                        invalidate();
                        if (listener != null) {
                            listener.onLiveHandwritingPreview(new ArrayList<>(hwStrokes));
                        }
                        handler.removeCallbacks(autoCommitRunnable);
                        handler.postDelayed(autoCommitRunnable, autoCommitDelayMs);
                    }
                }
                return true;
        }
        return false;
    }

    private boolean handleFreeDrawTouch(MotionEvent event, boolean hardwareEraser) {
        float docX = event.getX();
        float docY = event.getY() + scrollOffsetY;

        if (drawEraser || hardwareEraser) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                eraseFreeDrawNear(docX, docY);
            }
            return true;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                redoStack.clear();
                activeFreeStroke = new Models.InkStroke(drawColor, drawWidth, drawHighlighter);
                activeFreeStroke.points.add(new Models.InkPoint(docX, docY, event.getPressure(), event.getEventTime()));
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (activeFreeStroke != null) {
                    activeFreeStroke.points.add(new Models.InkPoint(docX, docY, event.getPressure(), event.getEventTime()));
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (activeFreeStroke != null && !activeFreeStroke.points.isEmpty()) {
                    freeDrawStrokes.add(activeFreeStroke);
                    activeFreeStroke = null;
                    if (listener != null) listener.onFreeDrawChanged(freeDrawStrokes);
                    invalidate();
                }
                return true;
        }
        return false;
    }

    private void eraseFreeDrawNear(float docX, float docY) {
        float radiusSq = UiUtils.dp(getContext(), 22) * UiUtils.dp(getContext(), 22);
        boolean changed = false;
        for (int i = freeDrawStrokes.size() - 1; i >= 0; i--) {
            Models.InkStroke s = freeDrawStrokes.get(i);
            for (Models.InkPoint p : s.points) {
                float dx = p.x - docX;
                float dy = p.y - docY;
                if (dx * dx + dy * dy <= radiusSq) {
                    freeDrawStrokes.remove(i);
                    changed = true;
                    break;
                }
            }
        }
        if (changed) {
            if (listener != null) listener.onFreeDrawChanged(freeDrawStrokes);
            invalidate();
        }
    }
}
