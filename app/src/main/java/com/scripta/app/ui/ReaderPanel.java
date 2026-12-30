package com.scripta.app.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.scripta.app.data.Models;
import com.scripta.app.data.ScriptaDbHelper;
import com.scripta.app.parser.CbzParser;
import com.scripta.app.parser.DocxParser;
import com.scripta.app.parser.EpubParser;
import com.scripta.app.parser.MarkdownRenderer;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Unified Multi-Format Document Reader Panel supporting:
 * - PDF (native PdfRenderer + pinch/zoom + stylus highlight/ink annotations + bookmarks)
 * - EPUB (chapter navigation + TOC + themes + typography + text highlights + quote to note)
 * - DOCX (OpenXML headings/tables/images + themes + highlights + quote to note)
 * - Markdown (.md) & Plain Text (.txt) (rendered HTML + themes + highlights + quote to note)
 * - CBZ Comics (natural-sorted image pages + zoom + manga/RTL toggle + bookmarks)
 */
public class ReaderPanel extends LinearLayout {

    public interface ReaderBridge {
        void onQuoteToNote(String quoteText, String sourceRef);
    }

    private final Context ctx;
    private final ScriptaDbHelper db;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ReaderBridge bridge;

    private Models.Book book;
    private Models.ReaderTheme theme = Models.ReaderTheme.LIGHT;
    private int fontSizePx = 18;
    private boolean useSerif = true;
    private boolean mangaRtl = false;

    // UI Components
    private final FrameLayout contentFrame;
    private final WebView webView;
    private final ZoomablePageView pageView;
    private final LinearLayout bottomBar;
    private final TextView pageInfoLabel;
    private final SeekBar pageSeekBar;
    private final TextView btnPrev;
    private final TextView btnNext;
    private final LinearLayout toolStrip;

    // Format-specific state
    private ParcelFileDescriptor pdfPfd;
    private PdfRenderer pdfRenderer;
    private Bitmap currentBitmap;

    private EpubParser.EpubBook epubBook;
    private File epubExtractDir;

    private List<String> cbzPages = new ArrayList<>();
    private String singleDocHtml = null;

    private int currentUnit = 0;
    private int totalUnits = 1;

    // PDF annotation controls
    private TextView btnAnnotateToggle;
    private boolean pdfHighlightTool = true;

    public ReaderPanel(Context context) {
        super(context);
        this.ctx = context;
        this.db = ScriptaDbHelper.getInstance(context);
        setOrientation(VERTICAL);
        setBackgroundColor(0xFFF5F2EB);

        // 1. Reader tool strip
        HorizontalScrollView toolScroll = new HorizontalScrollView(ctx);
        toolScroll.setHorizontalScrollBarEnabled(false);
        toolScroll.setBackgroundColor(0xFFFFFDF9);
        toolScroll.setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 6));

        toolStrip = new LinearLayout(ctx);
        toolStrip.setOrientation(HORIZONTAL);
        toolStrip.setGravity(Gravity.CENTER_VERTICAL);
        toolScroll.addView(toolStrip);
        addView(toolScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        View dividerTop = new View(ctx);
        dividerTop.setBackgroundColor(0xFFE2DDD2);
        addView(dividerTop, new LayoutParams(LayoutParams.MATCH_PARENT, UiUtils.dp(ctx, 1)));

        // 2. Main content container (WebView for text/EPUB/DOCX/MD/TXT, ZoomablePageView for PDF/CBZ)
        contentFrame = new FrameLayout(ctx);
        webView = new WebView(ctx);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (book != null && book.scrollOffset > 0 && currentUnit == book.currentPosition) {
                    view.postDelayed(() -> view.scrollTo(0, book.scrollOffset), 120);
                }
            }
        });

        pageView = new ZoomablePageView(ctx);
        pageView.setAnnotationChangeListener(strokes -> {
            if (book != null) {
                db.savePageAnnotation(book.id, currentUnit, Models.strokesToJson(strokes));
            }
        });

        contentFrame.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        contentFrame.addView(pageView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        addView(contentFrame, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        // 3. Bottom navigation bar (Prev / SeekBar / Page Info / Next)
        View dividerBot = new View(ctx);
        dividerBot.setBackgroundColor(0xFFE2DDD2);
        addView(dividerBot, new LayoutParams(LayoutParams.MATCH_PARENT, UiUtils.dp(ctx, 1)));

        bottomBar = new LinearLayout(ctx);
        bottomBar.setOrientation(HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(0xFFFFFDF9);
        bottomBar.setPadding(UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 6));

        btnPrev = UiUtils.makeChip(ctx, "◀", false, v -> navigateBy(mangaRtl ? 1 : -1));
        btnNext = UiUtils.makeChip(ctx, "▶", false, v -> navigateBy(mangaRtl ? -1 : 1));
        pageInfoLabel = new TextView(ctx);
        pageInfoLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pageInfoLabel.setTextColor(0xFF625E57);
        pageInfoLabel.setPadding(UiUtils.dp(ctx, 6), 0, UiUtils.dp(ctx, 6), 0);

        pageSeekBar = new SeekBar(ctx);
        pageSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    pageInfoLabel.setText((progress + 1) + " / " + totalUnits);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                goToUnit(seekBar.getProgress());
            }
        });

        bottomBar.addView(btnPrev);
        bottomBar.addView(pageSeekBar, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        bottomBar.addView(pageInfoLabel);
        bottomBar.addView(btnNext);
        addView(bottomBar, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public void setReaderBridge(ReaderBridge bridge) {
        this.bridge = bridge;
    }

    public void loadBook(Models.Book book) {
        closeResources();
        this.book = book;
        this.currentUnit = Math.max(0, book.currentPosition);
        this.totalUnits = Math.max(1, book.totalUnits);

        buildToolbarForFormat(book.format);

        boolean isImageBased = (book.format == Models.DocumentFormat.PDF || book.format == Models.DocumentFormat.CBZ);
        webView.setVisibility(isImageBased ? GONE : VISIBLE);
        pageView.setVisibility(isImageBased ? VISIBLE : GONE);
        pageView.setReaderTheme(theme);

        File file = new File(book.filePath);
        if (!file.exists()) {
            UiUtils.toast(ctx, "No se encontró el archivo del libro.");
            return;
        }

        executor.execute(() -> {
            try {
                switch (book.format) {
                    case PDF:
                        pdfPfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                        pdfRenderer = new PdfRenderer(pdfPfd);
                        totalUnits = Math.max(1, pdfRenderer.getPageCount());
                        break;
                    case CBZ:
                        cbzPages = CbzParser.listImageEntries(file);
                        totalUnits = Math.max(1, cbzPages.size());
                        break;
                    case EPUB:
                        epubBook = EpubParser.parseMetadataAndChapters(file);
                        epubExtractDir = new File(ctx.getCacheDir(), "epub_" + book.id);
                        EpubParser.extractToDir(file, epubExtractDir);
                        totalUnits = Math.max(1, epubBook.chapters.size());
                        break;
                    case DOCX:
                        File mediaDir = new File(ctx.getCacheDir(), "docx_media_" + book.id);
                        DocxParser.DocxResult dr = DocxParser.parseToHtml(file, mediaDir);
                        singleDocHtml = dr.bodyHtml;
                        totalUnits = 1;
                        break;
                    case MD:
                        String md = readFileUtf8(file);
                        singleDocHtml = MarkdownRenderer.markdownToHtml(md);
                        totalUnits = 1;
                        break;
                    case TXT:
                    default:
                        String txt = readFileUtf8(file);
                        singleDocHtml = MarkdownRenderer.plainTextToHtml(txt);
                        totalUnits = 1;
                        break;
                }
                if (currentUnit >= totalUnits) currentUnit = 0;
                mainHandler.post(() -> {
                    pageSeekBar.setMax(Math.max(0, totalUnits - 1));
                    bottomBar.setVisibility(totalUnits > 1 ? VISIBLE : GONE);
                    goToUnit(currentUnit);
                });
            } catch (Exception e) {
                mainHandler.post(() -> UiUtils.toast(ctx, "Error al abrir documento: " + e.getMessage()));
            }
        });
    }

    private void buildToolbarForFormat(Models.DocumentFormat format) {
        toolStrip.removeAllViews();

        // Bookmark button
        toolStrip.addView(UiUtils.makeChip(ctx, "🔖 Marcar", false, v -> addCurrentBookmark()));
        // Index / Bookmarks / Highlights dialog
        toolStrip.addView(UiUtils.makeChip(ctx, "📑 Índice", false, v -> showNavigationDialog()));
        // Theme switcher
        toolStrip.addView(UiUtils.makeChip(ctx, "🎨 Tema", false, v -> cycleTheme()));

        if (format == Models.DocumentFormat.PDF || format == Models.DocumentFormat.CBZ) {
            btnAnnotateToggle = UiUtils.makeAccentChip(ctx, "🖍 Anotar", false, v -> togglePdfAnnotate());
            toolStrip.addView(btnAnnotateToggle);
            toolStrip.addView(UiUtils.makeChip(ctx, "↩ Deshacer", false, v -> pageView.undoStroke()));
            toolStrip.addView(UiUtils.makeChip(ctx, "🔍 100%", false, v -> pageView.resetZoom()));
            if (format == Models.DocumentFormat.CBZ) {
                toolStrip.addView(UiUtils.makeChip(ctx, "⇄ Manga RTL", false, v -> {
                    mangaRtl = !mangaRtl;
                    UiUtils.styleChip(ctx, (TextView) v, mangaRtl);
                    UiUtils.toast(ctx, mangaRtl ? "Lectura derecha → izquierda" : "Lectura izquierda → derecha");
                }));
            }
        } else {
            // Text-based reader tools: Font size, Serif/Sans, Highlight selection, Quote to note
            toolStrip.addView(UiUtils.makeChip(ctx, "A-", false, v -> {
                fontSizePx = Math.max(13, fontSizePx - 2);
                renderCurrentTextUnit();
            }));
            toolStrip.addView(UiUtils.makeChip(ctx, "A+", false, v -> {
                fontSizePx = Math.min(30, fontSizePx + 2);
                renderCurrentTextUnit();
            }));
            toolStrip.addView(UiUtils.makeChip(ctx, "Aa", false, v -> {
                useSerif = !useSerif;
                renderCurrentTextUnit();
            }));
            toolStrip.addView(UiUtils.makeAccentChip(ctx, "🖍 Subrayar", false, v -> promptHighlightSelection()));
            toolStrip.addView(UiUtils.makeChip(ctx, "❝ Citar en nota", false, v -> quoteSelectionToNote()));
        }
    }

    private void togglePdfAnnotate() {
        boolean next = !pageView.isAnnotateMode();
        pageView.setAnnotateMode(next);
        UiUtils.styleAccentChip(ctx, btnAnnotateToggle, next);
        if (next) {
            showPdfInkToolPicker();
        } else {
            UiUtils.toast(ctx, "Modo zoom / desplazamiento");
        }
    }

    private void showPdfInkToolPicker() {
        String[] tools = {
                "Resaltador Amarillo",
                "Resaltador Verde",
                "Resaltador Rosa",
                "Pluma Azul Oscuro",
                "Pluma Roja",
                "Borrador de trazos"
        };
        new AlertDialog.Builder(ctx)
                .setTitle("Herramienta de anotación")
                .setItems(tools, (d, which) -> {
                    switch (which) {
                        case 0: pageView.setInkTool(0xFFFFF176, 22f, true, false); break;
                        case 1: pageView.setInkTool(0xFFA5D6A7, 22f, true, false); break;
                        case 2: pageView.setInkTool(0xFFF48FB1, 22f, true, false); break;
                        case 3: pageView.setInkTool(0xFF1F354D, 5f, false, false); break;
                        case 4: pageView.setInkTool(0xFFC6433A, 5f, false, false); break;
                        case 5: pageView.setInkTool(0, 12f, false, true); break;
                    }
                })
                .setNegativeButton("Cerrar", null)
                .show();
    }

    private void cycleTheme() {
        if (theme == Models.ReaderTheme.LIGHT) theme = Models.ReaderTheme.SEPIA;
        else if (theme == Models.ReaderTheme.SEPIA) theme = Models.ReaderTheme.DARK;
        else theme = Models.ReaderTheme.LIGHT;

        UiUtils.toast(ctx, "Tema: " + theme.label);
        if (book != null && (book.format == Models.DocumentFormat.PDF || book.format == Models.DocumentFormat.CBZ)) {
            pageView.setReaderTheme(theme);
        } else {
            renderCurrentTextUnit();
        }
    }

    public void navigateBy(int delta) {
        int next = currentUnit + delta;
        if (next >= 0 && next < totalUnits) {
            goToUnit(next);
        }
    }

    public void goToUnit(int index) {
        if (book == null) return;
        currentUnit = Math.max(0, Math.min(totalUnits - 1, index));
        pageSeekBar.setProgress(currentUnit);
        pageInfoLabel.setText((currentUnit + 1) + " / " + totalUnits);
        db.updateBookProgress(book.id, currentUnit, 0, totalUnits);

        if (book.format == Models.DocumentFormat.PDF) {
            renderPdfPage(currentUnit);
        } else if (book.format == Models.DocumentFormat.CBZ) {
            renderCbzPage(currentUnit);
        } else {
            renderCurrentTextUnit();
        }
    }

    private void renderPdfPage(int pageIndex) {
        executor.execute(() -> {
            if (pdfRenderer == null || pageIndex < 0 || pageIndex >= pdfRenderer.getPageCount()) return;
            try (PdfRenderer.Page page = pdfRenderer.openPage(pageIndex)) {
                int targetW = Math.min(2000, Math.max(1100, getWidth() * 2));
                int targetH = Math.max(1, (int) (targetW * ((float) page.getHeight() / Math.max(1, page.getWidth()))));
                Bitmap bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(0xFFFFFFFF);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                String savedJson = db.getPageAnnotation(book.id, pageIndex);
                List<Models.InkStroke> strokes = Models.strokesFromJson(savedJson);

                mainHandler.post(() -> {
                    Bitmap prev = currentBitmap;
                    currentBitmap = bmp;
                    pageView.setPageBitmap(bmp);
                    pageView.setStrokes(strokes);
                    if (prev != null && !prev.isRecycled()) prev.recycle();
                });
            } catch (Exception e) {
                mainHandler.post(() -> UiUtils.toast(ctx, "Error al renderizar página PDF."));
            }
        });
    }

    private void renderCbzPage(int pageIndex) {
        executor.execute(() -> {
            if (pageIndex < 0 || pageIndex >= cbzPages.size()) return;
            try {
                byte[] bytes = CbzParser.readPageBytes(new File(book.filePath), cbzPages.get(pageIndex));
                if (bytes == null) return;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                int sample = 1;
                while (opts.outWidth / sample > 2000 || opts.outHeight / sample > 2600) sample *= 2;
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = sample;
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                String savedJson = db.getPageAnnotation(book.id, pageIndex);
                List<Models.InkStroke> strokes = Models.strokesFromJson(savedJson);

                mainHandler.post(() -> {
                    if (bmp != null) {
                        Bitmap prev = currentBitmap;
                        currentBitmap = bmp;
                        pageView.setPageBitmap(bmp);
                        pageView.setStrokes(strokes);
                        if (prev != null && !prev.isRecycled()) prev.recycle();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> UiUtils.toast(ctx, "Error al cargar imagen CBZ."));
            }
        });
    }

    private void renderCurrentTextUnit() {
        if (book == null) return;
        executor.execute(() -> {
            try {
                String bodyHtml;
                String baseUrl = "file:///";
                if (book.format == Models.DocumentFormat.EPUB && epubBook != null && !epubBook.chapters.isEmpty()) {
                    EpubParser.Chapter ch = epubBook.chapters.get(currentUnit);
                    bodyHtml = EpubParser.readChapterBodyHtml(new File(book.filePath), ch.zipPath);
                    File chapterFile = new File(epubExtractDir, ch.zipPath);
                    File parent = chapterFile.getParentFile();
                    if (parent != null) {
                        baseUrl = "file://" + parent.getAbsolutePath() + "/";
                    }
                } else {
                    bodyHtml = singleDocHtml != null ? singleDocHtml : "<p></p>";
                }

                List<Models.Highlight> allHls = db.getHighlightsForBook(book.id);
                List<Models.Highlight> chapterHls = new ArrayList<>();
                for (Models.Highlight h : allHls) {
                    if (h.chapterOrPage == currentUnit) chapterHls.add(h);
                }

                String fullHtml = MarkdownRenderer.wrapReaderHtml(bodyHtml, theme, fontSizePx, useSerif, chapterHls);
                String finalBase = baseUrl;
                mainHandler.post(() -> webView.loadDataWithBaseURL(finalBase, fullHtml, "text/html", "UTF-8", null));
            } catch (Exception e) {
                mainHandler.post(() -> UiUtils.toast(ctx, "Error al cargar texto: " + e.getMessage()));
            }
        });
    }

    private void promptHighlightSelection() {
        webView.evaluateJavascript("scriptaGetSelection()", value -> {
            String text = cleanJsString(value);
            if (text.isEmpty()) {
                UiUtils.toast(ctx, "Primero selecciona texto en el libro manteniéndolo presionado.");
                return;
            }
            String[] labels = {"🟡 Amarillo", "🟢 Verde", "🌸 Rosa", "🔵 Azul", "❝ Solo citar en nota"};
            String[] colors = {"#FFF176", "#A5D6A7", "#F48FB1", "#90CAF9"};
            new AlertDialog.Builder(ctx)
                    .setTitle("Subrayar selección")
                    .setItems(labels, (d, which) -> {
                        if (which == 4) {
                            sendQuote(text);
                            return;
                        }
                        String hex = colors[which];
                        webView.evaluateJavascript("scriptaHighlightSelection('" + hex + "')", null);
                        Models.Highlight hl = new Models.Highlight();
                        hl.bookId = book.id;
                        hl.chapterOrPage = currentUnit;
                        hl.selectedText = text;
                        hl.colorHex = hex;
                        db.insertHighlight(hl);
                        UiUtils.toast(ctx, "Subrayado guardado");
                    })
                    .show();
        });
    }

    private void quoteSelectionToNote() {
        webView.evaluateJavascript("scriptaGetSelection()", value -> {
            String text = cleanJsString(value);
            if (text.isEmpty()) {
                UiUtils.toast(ctx, "Selecciona una frase en el libro para citarla en tu nota.");
                return;
            }
            sendQuote(text);
        });
    }

    private void sendQuote(String text) {
        if (bridge != null && book != null) {
            String ref = book.title + " (" + getCurrentLocationLabel() + ")";
            bridge.onQuoteToNote(text, ref);
            UiUtils.toast(ctx, "Cita enviada a la nota");
        }
    }

    private void addCurrentBookmark() {
        if (book == null) return;
        Models.Bookmark bm = new Models.Bookmark();
        bm.bookId = book.id;
        bm.positionIndex = currentUnit;
        bm.scrollOffset = webView.getScrollY();
        bm.label = getCurrentLocationLabel();
        db.insertBookmark(bm);
        UiUtils.toast(ctx, "Marcador guardado: " + bm.label);
    }

    private String getCurrentLocationLabel() {
        if (book.format == Models.DocumentFormat.EPUB && epubBook != null && currentUnit < epubBook.chapters.size()) {
            return epubBook.chapters.get(currentUnit).title;
        }
        if (book.format == Models.DocumentFormat.PDF || book.format == Models.DocumentFormat.CBZ) {
            return "Página " + (currentUnit + 1);
        }
        return "Posición " + (currentUnit + 1);
    }

    private void showNavigationDialog() {
        if (book == null) return;
        List<String> tabs = new ArrayList<>();
        if (book.format == Models.DocumentFormat.EPUB && epubBook != null && !epubBook.chapters.isEmpty()) {
            tabs.add("📖 Capítulos (" + epubBook.chapters.size() + ")");
        }
        List<Models.Bookmark> bms = db.getBookmarksForBook(book.id);
        List<Models.Highlight> hls = db.getHighlightsForBook(book.id);
        tabs.add("🔖 Marcadores (" + bms.size() + ")");
        tabs.add("🖍 Subrayados (" + hls.size() + ")");

        new AlertDialog.Builder(ctx)
                .setTitle("Navegación: " + book.title)
                .setItems(tabs.toArray(new String[0]), (d, which) -> {
                    String choice = tabs.get(which);
                    if (choice.startsWith("📖")) {
                        showChaptersDialog();
                    } else if (choice.startsWith("🔖")) {
                        showBookmarksDialog(bms);
                    } else {
                        showHighlightsDialog(hls);
                    }
                })
                .setNegativeButton("Cerrar", null)
                .show();
    }

    private void showChaptersDialog() {
        String[] titles = new String[epubBook.chapters.size()];
        for (int i = 0; i < epubBook.chapters.size(); i++) {
            titles[i] = (i == currentUnit ? "▶ " : "") + epubBook.chapters.get(i).title;
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Capítulos")
                .setItems(titles, (d, which) -> goToUnit(which))
                .show();
    }

    private void showBookmarksDialog(List<Models.Bookmark> bms) {
        if (bms.isEmpty()) {
            UiUtils.toast(ctx, "No tienes marcadores en este libro.");
            return;
        }
        String[] items = new String[bms.size()];
        for (int i = 0; i < bms.size(); i++) {
            items[i] = "🔖 " + bms.get(i).label;
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Marcadores")
                .setItems(items, (d, which) -> {
                    Models.Bookmark bm = bms.get(which);
                    goToUnit(bm.positionIndex);
                    if (bm.scrollOffset > 0) {
                        webView.postDelayed(() -> webView.scrollTo(0, bm.scrollOffset), 220);
                    }
                })
                .show();
    }

    private void showHighlightsDialog(List<Models.Highlight> hls) {
        if (hls.isEmpty()) {
            UiUtils.toast(ctx, "No tienes subrayados aún.");
            return;
        }
        String[] items = new String[hls.size()];
        for (int i = 0; i < hls.size(); i++) {
            String t = hls.get(i).selectedText;
            if (t.length() > 75) t = t.substring(0, 72) + "…";
            items[i] = "❝ " + t;
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Subrayados (toca para citar)")
                .setItems(items, (d, which) -> {
                    Models.Highlight hl = hls.get(which);
                    goToUnit(hl.chapterOrPage);
                    sendQuote(hl.selectedText);
                })
                .show();
    }

    private String cleanJsString(String raw) {
        if (raw == null || "null".equals(raw)) return "";
        String s = raw;
        if (s.startsWith("\"") && s.endsWith("\"") && s.length() >= 2) {
            s = s.substring(1, s.length() - 1);
        }
        return s.replace("\\n", "\n")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .trim();
    }

    private static String readFileUtf8(File f) throws Exception {
        byte[] data = new byte[(int) f.length()];
        try (FileInputStream fis = new FileInputStream(f)) {
            int off = 0, r;
            while (off < data.length && (r = fis.read(data, off, data.length - off)) != -1) {
                off += r;
            }
        }
        return new String(data, StandardCharsets.UTF_8);
    }

    public void saveScrollState() {
        if (book != null) {
            db.updateBookProgress(book.id, currentUnit, webView.getScrollY(), totalUnits);
        }
    }

    public void closeResources() {
        saveScrollState();
        try {
            if (pdfRenderer != null) {
                pdfRenderer.close();
                pdfRenderer = null;
            }
            if (pdfPfd != null) {
                pdfPfd.close();
                pdfPfd = null;
            }
        } catch (Exception ignored) {
        }
    }

    public void destroy() {
        closeResources();
        executor.shutdownNow();
        webView.destroy();
    }
}
