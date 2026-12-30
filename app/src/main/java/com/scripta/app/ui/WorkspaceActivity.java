package com.scripta.app.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.scripta.app.data.Models;
import com.scripta.app.data.ScriptaDbHelper;
import com.scripta.app.export.MarkdownExporter;
import com.scripta.app.export.PdfExporter;
import com.scripta.app.export.ScriptaFileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * Unified Reading + Note-Taking Workspace supporting:
 * - Fullscreen Reader mode
 * - Split-View Tablet/Landscape mode (Book on left + Hybrid Stylus Notebook on right with draggable divider)
 * - Fullscreen Notebook mode
 * - Export to Markdown (.md) and PDF (.pdf) via SAF or Share sheet
 */
public class WorkspaceActivity extends Activity {

    public static final String EXTRA_BOOK_ID = "extra_book_id";
    public static final String EXTRA_NOTE_ID = "extra_note_id";
    public static final String EXTRA_START_SPLIT = "extra_start_split";

    private static final int REQ_EXPORT_MD = 201;
    private static final int REQ_EXPORT_PDF = 202;

    private enum LayoutMode {
        READER_ONLY,
        SPLIT,
        NOTE_ONLY
    }

    private ScriptaDbHelper db;
    private Models.Book activeBook;
    private Models.Note activeNote;
    private LayoutMode layoutMode = LayoutMode.READER_ONLY;
    private float splitRatio = 0.52f; // Left reader share

    private LinearLayout workspaceContainer;
    private ReaderPanel readerPanel;
    private View splitDivider;
    private NoteEditorPanel noteEditorPanel;

    private TextView topTitle;
    private TextView chipModeReader;
    private TextView chipModeSplit;
    private TextView chipModeNote;

    private Models.Note pendingExportNote;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = ScriptaDbHelper.getInstance(this);

        long bookId = getIntent().getLongExtra(EXTRA_BOOK_ID, 0L);
        long noteId = getIntent().getLongExtra(EXTRA_NOTE_ID, 0L);
        boolean requestSplit = getIntent().getBooleanExtra(EXTRA_START_SPLIT, false);

        if (bookId > 0) {
            activeBook = db.getBookById(bookId);
        }
        if (noteId > 0) {
            activeNote = db.getNoteById(noteId);
            if (activeBook == null && activeNote != null && activeNote.bookId > 0) {
                activeBook = db.getBookById(activeNote.bookId);
            }
        }
        if (activeBook != null && activeNote == null) {
            activeNote = db.getOrCreateNoteForBook(activeBook);
        }
        if (activeNote == null) {
            activeNote = new Models.Note();
            activeNote.title = "Nueva nota";
            activeNote.content = "";
            activeNote.paperStyle = Models.PaperStyle.RULED;
            db.saveNote(activeNote);
        }

        buildUi();

        if (activeBook != null) {
            readerPanel.loadBook(activeBook);
        }
        noteEditorPanel.loadNote(activeNote);

        // Auto-pick Split-View on tablets or when explicitly requested
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        if (activeBook == null) {
            applyLayoutMode(LayoutMode.NOTE_ONLY);
        } else if (requestSplit || screenWidthDp >= 700) {
            applyLayoutMode(LayoutMode.SPLIT);
        } else {
            applyLayoutMode(LayoutMode.READER_ONLY);
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF5F2EB);

        // 1. Top Workspace Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xFF2E4C6D);
        topBar.setPadding(UiUtils.dp(this, 10), UiUtils.dp(this, 8), UiUtils.dp(this, 10), UiUtils.dp(this, 8));

        TextView btnBack = new TextView(this);
        btnBack.setText("←");
        btnBack.setTextColor(0xFFFFFFFF);
        btnBack.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        btnBack.setPadding(UiUtils.dp(this, 8), UiUtils.dp(this, 4), UiUtils.dp(this, 12), UiUtils.dp(this, 4));
        btnBack.setOnClickListener(v -> finish());

        topTitle = new TextView(this);
        topTitle.setText(activeBook != null ? activeBook.title : activeNote.title);
        topTitle.setTextColor(0xFFFFFFFF);
        topTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        topTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        topTitle.setSingleLine(true);

        topBar.addView(btnBack);
        topBar.addView(topTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (activeBook != null) {
            chipModeReader = makeTopToggle("📖 Libro", v -> applyLayoutMode(LayoutMode.READER_ONLY));
            chipModeSplit = makeTopToggle("◫ Dividida", v -> applyLayoutMode(LayoutMode.SPLIT));
            chipModeNote = makeTopToggle("📝 Notas", v -> applyLayoutMode(LayoutMode.NOTE_ONLY));
            topBar.addView(chipModeReader);
            topBar.addView(chipModeSplit);
            topBar.addView(chipModeNote);
        }

        root.addView(topBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 2. Main Split Container (horizontal on landscape/tablet, vertical on portrait phone when split)
        workspaceContainer = new LinearLayout(this);
        boolean isWide = getResources().getConfiguration().screenWidthDp >= 600;
        workspaceContainer.setOrientation(isWide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        readerPanel = new ReaderPanel(this);
        readerPanel.setReaderBridge((quoteText, sourceRef) -> {
            noteEditorPanel.appendQuoteFromReader(quoteText, sourceRef);
            if (layoutMode == LayoutMode.READER_ONLY) {
                applyLayoutMode(LayoutMode.SPLIT);
            }
        });

        splitDivider = new View(this);
        splitDivider.setBackgroundColor(0xFFD5CEBF);
        splitDivider.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                boolean horiz = workspaceContainer.getOrientation() == LinearLayout.HORIZONTAL;
                if (horiz && workspaceContainer.getWidth() > 0) {
                    float raw = event.getRawX() / (float) workspaceContainer.getWidth();
                    splitRatio = Math.max(0.28f, Math.min(0.72f, raw));
                } else if (!horiz && workspaceContainer.getHeight() > 0) {
                    int[] loc = new int[2];
                    workspaceContainer.getLocationOnScreen(loc);
                    float raw = (event.getRawY() - loc[1]) / (float) workspaceContainer.getHeight();
                    splitRatio = Math.max(0.28f, Math.min(0.72f, raw));
                }
                updateSplitWeights();
            }
            return true;
        });

        noteEditorPanel = new NoteEditorPanel(this);
        noteEditorPanel.setExportCallback(new NoteEditorPanel.ExportCallback() {
            @Override
            public void onExportMarkdown(Models.Note note) {
                startExportMarkdown(note);
            }

            @Override
            public void onExportPdf(Models.Note note) {
                startExportPdf(note);
            }
        });

        workspaceContainer.addView(readerPanel);
        workspaceContainer.addView(splitDivider);
        workspaceContainer.addView(noteEditorPanel);

        root.addView(workspaceContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private TextView makeTopToggle(String label, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setSingleLine(true);
        tv.setPadding(UiUtils.dp(this, 9), UiUtils.dp(this, 5), UiUtils.dp(this, 9), UiUtils.dp(this, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(UiUtils.dp(this, 5));
        tv.setLayoutParams(lp);
        tv.setOnClickListener(click);
        return tv;
    }

    private void styleTopToggle(TextView tv, boolean active) {
        if (tv == null) return;
        if (active) {
            tv.setTextColor(0xFF1F354D);
            tv.setBackground(UiUtils.roundedBg(0xFFFFFDF7, 14, 0, 0, this));
        } else {
            tv.setTextColor(0xFFE6EEF6);
            tv.setBackground(UiUtils.roundedBg(0xFF233C57, 14, 0, 0, this));
        }
    }

    private void applyLayoutMode(LayoutMode mode) {
        this.layoutMode = mode;
        styleTopToggle(chipModeReader, mode == LayoutMode.READER_ONLY);
        styleTopToggle(chipModeSplit, mode == LayoutMode.SPLIT);
        styleTopToggle(chipModeNote, mode == LayoutMode.NOTE_ONLY);

        boolean horiz = getResources().getConfiguration().screenWidthDp >= 600;
        workspaceContainer.setOrientation(horiz ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        if (mode == LayoutMode.READER_ONLY) {
            readerPanel.setVisibility(View.VISIBLE);
            splitDivider.setVisibility(View.GONE);
            noteEditorPanel.setVisibility(View.GONE);
            readerPanel.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        } else if (mode == LayoutMode.NOTE_ONLY) {
            readerPanel.setVisibility(View.GONE);
            splitDivider.setVisibility(View.GONE);
            noteEditorPanel.setVisibility(View.VISIBLE);
            noteEditorPanel.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        } else {
            readerPanel.setVisibility(View.VISIBLE);
            splitDivider.setVisibility(View.VISIBLE);
            noteEditorPanel.setVisibility(View.VISIBLE);
            updateSplitWeights();
        }
    }

    private void updateSplitWeights() {
        boolean horiz = workspaceContainer.getOrientation() == LinearLayout.HORIZONTAL;
        int divThickness = UiUtils.dp(this, 8);
        if (horiz) {
            readerPanel.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, splitRatio));
            splitDivider.setLayoutParams(new LinearLayout.LayoutParams(divThickness, LinearLayout.LayoutParams.MATCH_PARENT));
            noteEditorPanel.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - splitRatio));
        } else {
            readerPanel.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, splitRatio));
            splitDivider.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, divThickness));
            noteEditorPanel.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f - splitRatio));
        }
    }

    private void startExportMarkdown(Models.Note note) {
        this.pendingExportNote = note;
        String fileName = sanitizeFileName(note.title) + ".md";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/markdown");
        intent.putExtra(Intent.EXTRA_TITLE, fileName);
        try {
            startActivityForResult(intent, REQ_EXPORT_MD);
        } catch (Exception e) {
            shareFallback(note, false);
        }
    }

    private void startExportPdf(Models.Note note) {
        this.pendingExportNote = note;
        String fileName = sanitizeFileName(note.title) + ".pdf";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_TITLE, fileName);
        try {
            startActivityForResult(intent, REQ_EXPORT_PDF);
        } catch (Exception e) {
            shareFallback(note, true);
        }
    }

    private void shareFallback(Models.Note note, boolean pdf) {
        try {
            File dir = new File(getCacheDir(), "exports");
            if (!dir.exists()) dir.mkdirs();
            File outFile = new File(dir, sanitizeFileName(note.title) + (pdf ? ".pdf" : ".md"));
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                if (pdf) {
                    PdfExporter.writeToStream(fos, note, activeBook);
                } else {
                    List<Models.Highlight> hls = activeBook != null ? db.getHighlightsForBook(activeBook.id) : null;
                    MarkdownExporter.writeToStream(fos, note, activeBook, hls);
                }
            }
            Uri uri = ScriptaFileProvider.getUriForExportFile(this, outFile);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType(pdf ? "application/pdf" : "text/markdown");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "Compartir nota"));
        } catch (Exception e) {
            UiUtils.toast(this, "Error al exportar: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null || pendingExportNote == null) return;
        Uri uri = data.getData();
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) return;
            if (requestCode == REQ_EXPORT_MD) {
                List<Models.Highlight> hls = activeBook != null ? db.getHighlightsForBook(activeBook.id) : null;
                MarkdownExporter.writeToStream(out, pendingExportNote, activeBook, hls);
                UiUtils.toast(this, "Nota exportada a Markdown (.md)");
            } else if (requestCode == REQ_EXPORT_PDF) {
                PdfExporter.writeToStream(out, pendingExportNote, activeBook);
                UiUtils.toast(this, "Nota exportada a PDF (.pdf)");
            }
        } catch (Exception e) {
            UiUtils.toast(this, "No se pudo guardar el archivo: " + e.getMessage());
        }
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.trim().isEmpty()) return "Nota_Scripta";
        return name.trim().replaceAll("[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]", "_").replaceAll("\\s+", "_");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (readerPanel != null) readerPanel.saveScrollState();
        if (noteEditorPanel != null) noteEditorPanel.saveNow();
    }

    @Override
    protected void onDestroy() {
        if (readerPanel != null) readerPanel.destroy();
        if (noteEditorPanel != null) noteEditorPanel.destroy();
        super.onDestroy();
    }
}
