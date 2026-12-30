package com.scripta.app.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.scripta.app.data.Models;
import com.scripta.app.data.ScriptaDbHelper;
import com.scripta.app.handwriting.MlKitHandwritingEngine;

import java.util.List;

/**
 * Full-Screen Hybrid Note Editor Panel (v2.0 — Google ML Kit Digital Ink AI):
 * - ZERO bottom writing box! The ruled notebook fills the entire screen.
 * - ✎ Escribir IA (Default): Full-screen direct-on-page handwriting powered by Google ML Kit
 *   Digital Ink Recognition 19.0.0 (100% offline neural network after 1-time ~20 MB download).
 *   Uses pre-context from the current line, auto-inserts trailing space, auto-inserts newline
 *   when moving down a line, and offers top-5 clickable ML Kit candidate chips.
 * - ✍ Lápiz Sistema: Unblocks LinedNoteEditText completely (overlay GONE) for Android 14+ S Pen / Gboard.
 * - 🎨 Dibujo libre: Persistent full-screen vector drawing, highlighter, eraser, undo/redo.
 * - ⌨ Teclado: Standard keyboard editing.
 */
public class NoteEditorPanel extends LinearLayout {

    public interface ExportCallback {
        void onExportMarkdown(Models.Note note);
        void onExportPdf(Models.Note note);
    }

    private enum EditorMode {
        FULLSCREEN_WRITE,
        SYSTEM_STYLUS,
        FREE_DRAW,
        KEYBOARD
    }

    private final Context ctx;
    private final ScriptaDbHelper db;
    private final MlKitHandwritingEngine mlKitEngine = new MlKitHandwritingEngine();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Models.Note currentNote;
    private EditorMode editorMode = EditorMode.FULLSCREEN_WRITE;
    private ExportCallback exportCallback;

    // UI elements
    private final EditText titleInput;
    private final LinedNoteEditText noteEditText;
    private final StylusOverlayView stylusOverlay;

    private final TextView chipFullscreenWrite;
    private final TextView chipSystemStylus;
    private final TextView chipFreeDraw;
    private final TextView chipKeyboard;
    private final TextView chipPalmRejection;
    private final TextView chipPaperStyle;

    // Compact single-row contextual bars (no bottom box!)
    private final LinearLayout quickWriteBar;
    private final LinearLayout suggestionRow;
    private final LinearLayout systemStylusBar;
    private final LinearLayout freeDrawBar;

    private String mlKitChipText = "⬇ IA (ES)…";
    private boolean mlKitChipReady = false;
    private List<String> lastSuggestions = null;

    private int lastInsertedStart = -1;
    private int lastInsertedEnd = -1;
    private float lastCommitMaxY = -1f;
    private boolean suppressSave = false;

    private final Runnable autoSaveRunnable = this::saveNow;

    public NoteEditorPanel(Context context) {
        super(context);
        this.ctx = context;
        this.db = ScriptaDbHelper.getInstance(context);
        setOrientation(VERTICAL);
        setBackgroundColor(0xFFFFFDF7);

        // 1. Compact Title row + Export button
        LinearLayout titleRow = new LinearLayout(ctx);
        titleRow.setOrientation(HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setBackgroundColor(0xFFFFFDF9);
        titleRow.setPadding(UiUtils.dp(ctx, 14), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4));

        titleInput = new EditText(ctx);
        titleInput.setHint("Título de la nota…");
        titleInput.setBackgroundColor(0x00000000);
        titleInput.setTextColor(0xFF1F1E1C);
        titleInput.setHintTextColor(0xFF9A948A);
        titleInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        titleInput.setTypeface(null, android.graphics.Typeface.BOLD);
        titleInput.setSingleLine(true);
        titleInput.addTextChangedListener(new SimpleWatcher(this::scheduleSave));

        TextView btnExport = UiUtils.makeChip(ctx, "↗ Exportar", false, v -> showExportMenu());
        titleRow.addView(titleInput, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(btnExport);
        addView(titleRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 2. Mode switcher strip
        HorizontalScrollView modeScroll = new HorizontalScrollView(ctx);
        modeScroll.setHorizontalScrollBarEnabled(false);
        modeScroll.setBackgroundColor(0xFFFFFDF9);
        modeScroll.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 2), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 6));

        LinearLayout modeRow = new LinearLayout(ctx);
        modeRow.setOrientation(HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);

        chipFullscreenWrite = UiUtils.makeAccentChip(ctx, "✨ Escribir IA", true, v -> setEditorMode(EditorMode.FULLSCREEN_WRITE));
        chipSystemStylus = UiUtils.makeChip(ctx, "✍ Lápiz Sistema", false, v -> setEditorMode(EditorMode.SYSTEM_STYLUS));
        chipFreeDraw = UiUtils.makeChip(ctx, "🎨 Dibujo libre", false, v -> setEditorMode(EditorMode.FREE_DRAW));
        chipKeyboard = UiUtils.makeChip(ctx, "⌨ Teclado", false, v -> setEditorMode(EditorMode.KEYBOARD));
        chipPalmRejection = UiUtils.makeChip(ctx, "🖐 Solo lápiz", false, v -> togglePalmRejection());
        chipPaperStyle = UiUtils.makeChip(ctx, "📄 Rayado", false, v -> cyclePaperStyle());

        modeRow.addView(chipFullscreenWrite);
        modeRow.addView(chipSystemStylus);
        modeRow.addView(chipFreeDraw);
        modeRow.addView(chipKeyboard);
        modeRow.addView(chipPalmRejection);
        modeRow.addView(chipPaperStyle);
        modeScroll.addView(modeRow);
        addView(modeScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 3a. Slim 1-row ML Kit AI status + suggestions strip (zero bottom box!)
        quickWriteBar = new LinearLayout(ctx);
        quickWriteBar.setOrientation(HORIZONTAL);
        quickWriteBar.setGravity(Gravity.CENTER_VERTICAL);
        quickWriteBar.setBackgroundColor(0xFFFAF3EC);
        quickWriteBar.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4));

        HorizontalScrollView sugScroll = new HorizontalScrollView(ctx);
        sugScroll.setHorizontalScrollBarEnabled(false);
        suggestionRow = new LinearLayout(ctx);
        suggestionRow.setOrientation(HORIZONTAL);
        suggestionRow.setGravity(Gravity.CENTER_VERTICAL);
        sugScroll.addView(suggestionRow);
        quickWriteBar.addView(sugScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(quickWriteBar, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 3b. Slim 1-row System Stylus / Gboard Handwriting strip
        systemStylusBar = new LinearLayout(ctx);
        systemStylusBar.setOrientation(HORIZONTAL);
        systemStylusBar.setGravity(Gravity.CENTER_VERTICAL);
        systemStylusBar.setBackgroundColor(0xFFEEF4FA);
        systemStylusBar.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4));
        systemStylusBar.setVisibility(GONE);

        HorizontalScrollView sysScroll = new HorizontalScrollView(ctx);
        sysScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sysRow = new LinearLayout(ctx);
        sysRow.setOrientation(HORIZONTAL);
        sysRow.setGravity(Gravity.CENTER_VERTICAL);
        sysRow.addView(UiUtils.makeChip(ctx, "🌐 Teclado a mano", true, v -> openHandwritingKeyboardPicker()));
        sysRow.addView(UiUtils.makeChip(ctx, "❓ Activar Gboard / S Pen", false, v -> showHandwritingSetupGuide()));
        sysRow.addView(UiUtils.makeChip(ctx, "↵ Renglón", false, v -> insertRawControl("\n")));
        sysScroll.addView(sysRow);
        systemStylusBar.addView(sysScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(systemStylusBar, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 3c. Slim 1-row Freehand Drawing bar
        freeDrawBar = new LinearLayout(ctx);
        freeDrawBar.setOrientation(HORIZONTAL);
        freeDrawBar.setGravity(Gravity.CENTER_VERTICAL);
        freeDrawBar.setBackgroundColor(0xFFF0EDE6);
        freeDrawBar.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4));
        freeDrawBar.setVisibility(GONE);
        buildFreeDrawToolbar();
        addView(freeDrawBar, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        View topDivider = new View(ctx);
        topDivider.setBackgroundColor(0xFFE2DDD2);
        addView(topDivider, new LayoutParams(LayoutParams.MATCH_PARENT, UiUtils.dp(ctx, 1)));

        // 4. FULL-SCREEN Ruled Notebook Canvas (fills 100% of remaining vertical space!)
        FrameLayout canvasStack = new FrameLayout(ctx);

        noteEditText = new LinedNoteEditText(ctx);
        noteEditText.setHint("Escribe directo sobre cualquier renglón…");
        noteEditText.addTextChangedListener(new SimpleWatcher(this::scheduleSave));

        stylusOverlay = new StylusOverlayView(ctx);
        noteEditText.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) ->
                stylusOverlay.setScrollOffsetY(scrollY));
        stylusOverlay.setListener(new StylusOverlayView.Listener() {
            @Override
            public void onLiveHandwritingPreview(List<Models.InkStroke> currentStrokes) {
                runLivePreview(currentStrokes);
            }

            @Override
            public void onHandwritingReady(List<Models.InkStroke> capturedStrokes, float minY, float maxY) {
                processCapturedHandwriting(capturedStrokes, minY, maxY);
            }

            @Override
            public void onFreeDrawChanged(List<Models.InkStroke> persistentStrokes) {
                noteEditText.setEmbeddedStrokes(persistentStrokes);
                scheduleSave();
            }

            @Override
            public void onQuickTapOnPaper(float x, float y) {
                int offset = noteEditText.getOffsetForPosition(x, y);
                if (offset >= 0 && offset <= noteEditText.getText().length()) {
                    noteEditText.requestFocus();
                    noteEditText.setSelection(offset);
                    lastCommitMaxY = -1f;
                }
            }
        });

        canvasStack.addView(noteEditText, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        canvasStack.addView(stylusOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        addView(canvasStack, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        // Listen to ML Kit neural model download / ready status
        mlKitEngine.setStatusListener((status, lang, msg) -> {
            String code = lang.toUpperCase();
            if (status == MlKitHandwritingEngine.Status.READY) {
                mlKitChipText = "✨ IA " + code;
                mlKitChipReady = true;
            } else if (status == MlKitHandwritingEngine.Status.DOWNLOADING) {
                mlKitChipText = "⬇ Bajando IA " + code + "…";
                mlKitChipReady = false;
            } else if (status == MlKitHandwritingEngine.Status.ERROR) {
                mlKitChipText = "⚠ Reintentar IA";
                mlKitChipReady = false;
                UiUtils.toast(ctx, msg);
            } else {
                mlKitChipText = "⏳ IA " + code + "…";
                mlKitChipReady = false;
            }
            refreshSuggestionBar(lastSuggestions);
        });

        refreshSuggestionBar(null);
        setEditorMode(EditorMode.FULLSCREEN_WRITE);
    }

    public void setExportCallback(ExportCallback cb) {
        this.exportCallback = cb;
    }

    public void loadNote(Models.Note note) {
        this.currentNote = note;
        suppressSave = true;
        titleInput.setText(note.title != null ? note.title : "");
        noteEditText.setText(note.content != null ? note.content : "");
        noteEditText.setSelection(noteEditText.getText().length());
        noteEditText.setPaperStyle(note.paperStyle);
        chipPaperStyle.setText("📄 " + note.paperStyle.label);
        List<Models.InkStroke> loadedStrokes = Models.strokesFromJson(note.strokesJson);
        stylusOverlay.setFreeDrawStrokes(loadedStrokes);
        noteEditText.setEmbeddedStrokes(loadedStrokes);
        lastInsertedStart = -1;
        lastInsertedEnd = -1;
        lastCommitMaxY = -1f;
        suppressSave = false;
    }

    public Models.Note getCurrentNoteSnapshot() {
        if (currentNote == null) currentNote = new Models.Note();
        currentNote.title = titleInput.getText().toString().trim();
        if (currentNote.title.isEmpty()) currentNote.title = "Nota sin título";
        currentNote.content = noteEditText.getText().toString();
        currentNote.strokesJson = Models.strokesToJson(stylusOverlay.getFreeDrawStrokes());
        currentNote.paperStyle = noteEditText.getPaperStyle();
        return currentNote;
    }

    public void appendQuoteFromReader(String quote, String sourceRef) {
        String existing = noteEditText.getText().toString();
        String prefix = existing.isEmpty() || existing.endsWith("\n\n") ? "" : (existing.endsWith("\n") ? "\n" : "\n\n");
        String block = prefix + "❝ " + quote.trim() + " ❞\n— " + sourceRef + "\n\n";
        noteEditText.getText().append(block);
        noteEditText.setSelection(noteEditText.getText().length());
        saveNow();
    }

    private void setEditorMode(EditorMode mode) {
        this.editorMode = mode;

        UiUtils.styleAccentChip(ctx, chipFullscreenWrite, mode == EditorMode.FULLSCREEN_WRITE);
        UiUtils.styleChip(ctx, chipSystemStylus, mode == EditorMode.SYSTEM_STYLUS);
        UiUtils.styleChip(ctx, chipFreeDraw, mode == EditorMode.FREE_DRAW);
        UiUtils.styleChip(ctx, chipKeyboard, mode == EditorMode.KEYBOARD);

        quickWriteBar.setVisibility(mode == EditorMode.FULLSCREEN_WRITE ? VISIBLE : GONE);
        systemStylusBar.setVisibility(mode == EditorMode.SYSTEM_STYLUS ? VISIBLE : GONE);
        freeDrawBar.setVisibility(mode == EditorMode.FREE_DRAW ? VISIBLE : GONE);

        switch (mode) {
            case FULLSCREEN_WRITE:
                noteEditText.setSystemStylusEnabled(false);
                noteEditText.setShowSoftInputOnFocus(false);
                noteEditText.setDrawEmbeddedStrokes(true);
                hideKeyboard();
                stylusOverlay.setMode(StylusOverlayView.Mode.HANDWRITING_TO_TEXT);
                stylusOverlay.setVisibility(VISIBLE);
                refreshSuggestionBar(lastSuggestions);
                break;

            case SYSTEM_STYLUS:
                stylusOverlay.setMode(StylusOverlayView.Mode.PASSTHROUGH);
                stylusOverlay.setVisibility(GONE);
                noteEditText.setDrawEmbeddedStrokes(true);
                noteEditText.setShowSoftInputOnFocus(true);
                noteEditText.setSystemStylusEnabled(true);
                noteEditText.requestFocus();
                break;

            case FREE_DRAW:
                noteEditText.setSystemStylusEnabled(false);
                hideKeyboard();
                noteEditText.setDrawEmbeddedStrokes(false);
                stylusOverlay.setScrollOffsetY(noteEditText.getScrollY());
                stylusOverlay.setMode(StylusOverlayView.Mode.FREE_DRAW);
                stylusOverlay.setVisibility(VISIBLE);
                break;

            case KEYBOARD:
                stylusOverlay.setMode(StylusOverlayView.Mode.PASSTHROUGH);
                stylusOverlay.setVisibility(GONE);
                noteEditText.setDrawEmbeddedStrokes(true);
                noteEditText.setSystemStylusEnabled(false);
                noteEditText.setShowSoftInputOnFocus(true);
                noteEditText.requestFocus();
                InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(noteEditText, InputMethodManager.SHOW_IMPLICIT);
                break;
        }
    }

    private String getPreContextForCursor() {
        Editable ed = noteEditText.getText();
        int sel = noteEditText.getSelectionStart();
        if (sel < 0 || sel > ed.length()) sel = ed.length();
        int start = Math.max(0, sel - 20);
        return ed.subSequence(start, sel).toString();
    }

    private void runLivePreview(List<Models.InkStroke> strokes) {
        mlKitEngine.recognize(strokes, getPreContextForCursor(), stylusOverlay.getWidth(),
                (primary, candidates, fromMlKit) -> {
                    if (primary != null && !primary.isEmpty()) {
                        stylusOverlay.setLivePreviewText(primary);
                    }
                });
    }

    private void processCapturedHandwriting(List<Models.InkStroke> strokes, float minY, float maxY) {
        mlKitEngine.recognize(strokes, getPreContextForCursor(), stylusOverlay.getWidth(),
                (primary, candidates, fromMlKit) -> {
                    if (primary == null || primary.isEmpty()) return;
                    insertRecognizedTextAtCursor(primary, minY, maxY);
                    lastSuggestions = candidates;
                    refreshSuggestionBar(candidates);
                });
    }

    /**
     * Inserts recognized text directly on the active line WITH an automatic trailing space (" "),
     * smart punctuation spacing, and automatic newline when the user moves down to a lower line!
     */
    private void insertRecognizedTextAtCursor(String word, float strokeMinY, float strokeMaxY) {
        Editable ed = noteEditText.getText();
        int sel = noteEditText.getSelectionStart();
        if (sel < 0 || sel > ed.length()) sel = ed.length();

        int lineH = Math.max(UiUtils.dp(ctx, 28), noteEditText.getLineHeight());
        boolean movedToLowerLine = lastCommitMaxY > 0f && strokeMinY > lastCommitMaxY + lineH * 0.65f;
        lastCommitMaxY = strokeMaxY;

        if (isPunctuationOnly(word)) {
            if (sel > 0 && ed.charAt(sel - 1) == ' ') {
                ed.delete(sel - 1, sel);
                sel--;
            }
            String insert = word + " ";
            ed.insert(sel, insert);
            lastInsertedStart = sel;
            lastInsertedEnd = sel + word.length();
            noteEditText.setSelection(sel + insert.length());
            scheduleSave();
            return;
        }

        StringBuilder prefix = new StringBuilder();
        if (movedToLowerLine && sel > 0 && ed.charAt(sel - 1) != '\n') {
            if (ed.charAt(sel - 1) == ' ') {
                ed.delete(sel - 1, sel);
                sel--;
            }
            prefix.append('\n');
        } else if (sel > 0 && !Character.isWhitespace(ed.charAt(sel - 1))) {
            prefix.append(' ');
        }

        // Always append an automatic trailing space so you immediately write the next word!
        String insert = prefix + word + " ";
        ed.insert(sel, insert);

        lastInsertedStart = sel + prefix.length();
        lastInsertedEnd = lastInsertedStart + word.length();
        noteEditText.setSelection(sel + insert.length());
        scheduleSave();
    }

    private void replaceLastInsertedWord(String replacement) {
        Editable ed = noteEditText.getText();
        if (lastInsertedStart >= 0 && lastInsertedEnd <= ed.length() && lastInsertedStart <= lastInsertedEnd) {
            ed.replace(lastInsertedStart, lastInsertedEnd, replacement);
            lastInsertedEnd = lastInsertedStart + replacement.length();
            int cursorPos = Math.min(ed.length(), lastInsertedEnd + (lastInsertedEnd < ed.length() && ed.charAt(lastInsertedEnd) == ' ' ? 1 : 0));
            noteEditText.setSelection(cursorPos);
            scheduleSave();
        }
    }

    private void refreshSuggestionBar(List<String> suggestions) {
        suggestionRow.removeAllViews();

        // ML Kit AI Status / Language Switcher chip
        TextView aiChip = UiUtils.makeChip(ctx, mlKitChipText, mlKitChipReady, v -> onAiChipClick());
        suggestionRow.addView(aiChip);

        if (suggestions != null && !suggestions.isEmpty()) {
            for (int i = 0; i < suggestions.size(); i++) {
                final String cand = suggestions.get(i);
                TextView chip = UiUtils.makeChip(ctx, cand, i == 0, v -> replaceLastInsertedWord(cand));
                suggestionRow.addView(chip);
            }
        }

        suggestionRow.addView(UiUtils.makeAccentChip(ctx, "✓", true, v -> stylusOverlay.commitPendingHandwriting()));
        suggestionRow.addView(UiUtils.makeChip(ctx, "✕", false, v -> stylusOverlay.cancelPendingHandwriting()));
        suggestionRow.addView(UiUtils.makeChip(ctx, "↵", false, v -> {
            insertRawControl("\n");
            lastInsertedStart = -1;
            lastCommitMaxY = -1f;
        }));
        suggestionRow.addView(UiUtils.makeChip(ctx, "⌫", false, v -> deleteLastChar()));
        suggestionRow.addView(UiUtils.makeChip(ctx, "⏱", false, v -> showDelayPicker()));
    }

    private void onAiChipClick() {
        if (mlKitEngine.getStatus() == MlKitHandwritingEngine.Status.ERROR) {
            mlKitEngine.retryDownload();
            return;
        }
        String[] langs = {"Español (es) — 100% offline tras descarga (~20 MB)", "English (en) — 100% offline tras descarga (~20 MB)"};
        new AlertDialog.Builder(ctx)
                .setTitle("Modelo IA Google ML Kit")
                .setItems(langs, (d, which) -> {
                    String tag = which == 0 ? "es" : "en";
                    mlKitEngine.setLanguage(tag);
                    UiUtils.toast(ctx, "Idioma IA: " + (which == 0 ? "Español" : "Inglés"));
                })
                .setNegativeButton("Cerrar", null)
                .show();
    }

    private void insertRawControl(String s) {
        Editable ed = noteEditText.getText();
        int sel = noteEditText.getSelectionStart();
        if (sel < 0 || sel > ed.length()) sel = ed.length();
        ed.insert(sel, s);
        noteEditText.setSelection(sel + s.length());
        scheduleSave();
    }

    private void deleteLastChar() {
        Editable ed = noteEditText.getText();
        int sel = noteEditText.getSelectionStart();
        if (sel <= 0) sel = ed.length();
        if (sel > 0) {
            ed.delete(sel - 1, sel);
            noteEditText.setSelection(Math.max(0, sel - 1));
            lastInsertedStart = -1;
            scheduleSave();
        }
    }

    private void showDelayPicker() {
        String[] labels = {"Rápido (650 ms)", "Normal (900 ms)", "Pausado (1.4 s)", "Manual (solo con ✓)"};
        long[] values = {650L, 900L, 1400L, 2800L};
        new AlertDialog.Builder(ctx)
                .setTitle("Pausa antes de convertir a texto")
                .setItems(labels, (d, which) -> {
                    stylusOverlay.setAutoCommitDelayMs(values[which]);
                    UiUtils.toast(ctx, "Pausa ajustada: " + labels[which]);
                })
                .show();
    }

    private void openHandwritingKeyboardPicker() {
        noteEditText.requestFocus();
        InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(noteEditText, InputMethodManager.SHOW_IMPLICIT);
            imm.showInputMethodPicker();
        }
    }

    private void showHandwritingSetupGuide() {
        String apiNote = Build.VERSION.SDK_INT >= 34
                ? "Tu Android (" + Build.VERSION.RELEASE + ") soporta escritura directa con lápiz activo sobre los renglones.\n\n"
                : "";
        new AlertDialog.Builder(ctx)
                .setTitle("Activar Lápiz Sistema (Gboard / Samsung)")
                .setMessage(apiNote
                        + "• En Samsung S Pen: Ajustes → Funciones avanzadas → S Pen → 'S Pen a texto'.\n"
                        + "• En Gboard: Ajustes del teclado (⚙) → Idiomas → Español → activa 'Escritura a mano'.")
                .setPositiveButton("Abrir ajustes de teclado", (d, w) -> {
                    try {
                        ctx.startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
                    } catch (Exception e) {
                        UiUtils.toast(ctx, "Abre Ajustes → Sistema → Teclado");
                    }
                })
                .setNegativeButton("Cerrar", null)
                .show();
    }

    private void buildFreeDrawToolbar() {
        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        row.addView(UiUtils.makeChip(ctx, "⚫ Negro", true, v ->
                stylusOverlay.setFreeDrawTool(0xFF1F1E1C, 4.5f, false, false)));
        row.addView(UiUtils.makeChip(ctx, "🔵 Azul", false, v ->
                stylusOverlay.setFreeDrawTool(0xFF2E4C6D, 4.5f, false, false)));
        row.addView(UiUtils.makeChip(ctx, "🔴 Rojo", false, v ->
                stylusOverlay.setFreeDrawTool(0xFFC45D3E, 4.5f, false, false)));
        row.addView(UiUtils.makeChip(ctx, "🟢 Verde", false, v ->
                stylusOverlay.setFreeDrawTool(0xFF2E7D5B, 4.5f, false, false)));
        row.addView(UiUtils.makeChip(ctx, "🖍 Resaltar", false, v ->
                stylusOverlay.setFreeDrawTool(0xFFFFF176, 26f, true, false)));
        row.addView(UiUtils.makeChip(ctx, "🧹 Borrar", false, v ->
                stylusOverlay.setFreeDrawTool(0, 12f, false, true)));
        row.addView(UiUtils.makeChip(ctx, "↩", false, v -> stylusOverlay.undoFreeDraw()));
        row.addView(UiUtils.makeChip(ctx, "↪", false, v -> stylusOverlay.redoFreeDraw()));
        row.addView(UiUtils.makeChip(ctx, "🗑 Limpiar", false, v ->
                new AlertDialog.Builder(ctx)
                        .setTitle("¿Borrar todos los dibujos?")
                        .setMessage("Tu texto escrito no se borrará.")
                        .setPositiveButton("Borrar dibujos", (d, w) -> stylusOverlay.clearFreeDraw())
                        .setNegativeButton("Cancelar", null)
                        .show()));

        scroll.addView(row);
        freeDrawBar.addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private void togglePalmRejection() {
        boolean next = !stylusOverlay.isStylusOnlyPalmRejection();
        stylusOverlay.setStylusOnlyPalmRejection(next);
        UiUtils.styleChip(ctx, chipPalmRejection, next);
        UiUtils.toast(ctx, next
                ? "Rechazo de palma ACTIVO: solo escribe el lápiz óptico, el dedo desplaza."
                : "Modo libre: escribe con lápiz o con el dedo (2 dedos para desplazar).");
    }

    private void cyclePaperStyle() {
        Models.PaperStyle cur = noteEditText.getPaperStyle();
        Models.PaperStyle next;
        switch (cur) {
            case RULED: next = Models.PaperStyle.GRID; break;
            case GRID: next = Models.PaperStyle.DOTTED; break;
            case DOTTED: next = Models.PaperStyle.BLANK; break;
            default: next = Models.PaperStyle.RULED; break;
        }
        noteEditText.setPaperStyle(next);
        chipPaperStyle.setText("📄 " + next.label);
        scheduleSave();
    }

    private void showExportMenu() {
        saveNow();
        String[] options = {"Exportar como Markdown (.md)", "Exportar como PDF con dibujos (.pdf)"};
        new AlertDialog.Builder(ctx)
                .setTitle("Exportar nota")
                .setItems(options, (d, which) -> {
                    if (exportCallback == null) return;
                    if (which == 0) exportCallback.onExportMarkdown(getCurrentNoteSnapshot());
                    else exportCallback.onExportPdf(getCurrentNoteSnapshot());
                })
                .show();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(noteEditText.getWindowToken(), 0);
    }

    private static boolean isPunctuationOnly(String s) {
        return s.length() == 1 && ".,?!:;".indexOf(s.charAt(0)) >= 0;
    }

    private void scheduleSave() {
        if (suppressSave) return;
        mainHandler.removeCallbacks(autoSaveRunnable);
        mainHandler.postDelayed(autoSaveRunnable, 500L);
    }

    public void saveNow() {
        mainHandler.removeCallbacks(autoSaveRunnable);
        if (suppressSave || currentNote == null) return;
        db.saveNote(getCurrentNoteSnapshot());
    }

    public void destroy() {
        saveNow();
        mlKitEngine.close();
    }

    private static class SimpleWatcher implements TextWatcher {
        private final Runnable onChange;
        SimpleWatcher(Runnable onChange) { this.onChange = onChange; }
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable s) { onChange.run(); }
    }
}
