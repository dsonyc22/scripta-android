package com.scripta.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.scripta.app.data.Models;
import com.scripta.app.data.SampleContentSeeder;
import com.scripta.app.data.ScriptaDbHelper;
import com.scripta.app.parser.DocumentImporter;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Main Scripta Home Screen:
 * - Tab 1: Biblioteca (PDF, EPUB, DOCX, MD, TXT, CBZ with covers, format badges, progress, 1-tap Split-View)
 * - Tab 2: Notas (Standalone & book-linked hybrid stylus notebooks)
 * - Tab 3: Lápiz y Ajustes (Stylus guide, Android 14+ capability status, 100% offline local storage stats)
 */
public class MainActivity extends Activity {

    private static final int REQ_IMPORT_DOC = 101;

    private enum Tab { LIBRARY, NOTES, SETTINGS }

    private ScriptaDbHelper db;
    private Tab activeTab = Tab.LIBRARY;
    private String searchQuery = "";

    private LinearLayout listContainer;
    private EditText searchInput;
    private TextView actionButton;
    private TextView navLibrary, navNotes, navSettings;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = ScriptaDbHelper.getInstance(this);
        SampleContentSeeder.seedIfNeeded(this);

        buildUi();
        handleIncomingViewIntent(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderActiveTab();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIncomingViewIntent(intent);
    }

    private void handleIncomingViewIntent(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            importUriAndOpen(intent.getData());
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF5F2EB);

        // 1. Header Bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(0xFFFFFDF9);
        header.setPadding(UiUtils.dp(this, 18), UiUtils.dp(this, 14), UiUtils.dp(this, 16), UiUtils.dp(this, 12));

        LinearLayout brandCol = new LinearLayout(this);
        brandCol.setOrientation(LinearLayout.VERTICAL);

        TextView appTitle = new TextView(this);
        appTitle.setText("Scripta");
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        appTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        appTitle.setTextColor(0xFF2E4C6D);

        TextView appSub = new TextView(this);
        appSub.setText("Lectura multiformato y notas con lápiz • 100% local");
        appSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        appSub.setTextColor(0xFF625E57);

        brandCol.addView(appTitle);
        brandCol.addView(appSub);

        actionButton = new TextView(this);
        actionButton.setText("+ Importar libro");
        actionButton.setTextColor(0xFFFFFFFF);
        actionButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        actionButton.setTypeface(null, android.graphics.Typeface.BOLD);
        actionButton.setPadding(UiUtils.dp(this, 14), UiUtils.dp(this, 9), UiUtils.dp(this, 14), UiUtils.dp(this, 9));
        actionButton.setBackground(UiUtils.roundedBg(0xFFC45D3E, 20, 0, 0, this));
        actionButton.setOnClickListener(v -> onPrimaryActionClick());

        header.addView(brandCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(actionButton);
        root.addView(header);

        // 2. Search Bar
        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setBackgroundColor(0xFFFFFDF9);
        searchWrap.setPadding(UiUtils.dp(this, 16), UiUtils.dp(this, 2), UiUtils.dp(this, 16), UiUtils.dp(this, 10));

        searchInput = new EditText(this);
        searchInput.setHint("🔍 Buscar libros, autores o notas…");
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        searchInput.setTextColor(0xFF1F1E1C);
        searchInput.setHintTextColor(0xFF9A948A);
        searchInput.setSingleLine(true);
        searchInput.setPadding(UiUtils.dp(this, 14), UiUtils.dp(this, 9), UiUtils.dp(this, 14), UiUtils.dp(this, 9));
        searchInput.setBackground(UiUtils.roundedBg(0xFFF3EFE6, 18, 0xFFE2DDD2, 1, this));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString();
                renderActiveTab();
            }
        });
        searchWrap.addView(searchInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(searchWrap);

        View topDiv = new View(this);
        topDiv.setBackgroundColor(0xFFE2DDD2);
        root.addView(topDiv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(this, 1)));

        // 3. Scrollable Main Content
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(UiUtils.dp(this, 16), UiUtils.dp(this, 14), UiUtils.dp(this, 16), UiUtils.dp(this, 24));
        scroll.addView(listContainer);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // 4. Bottom Navigation Bar
        View botDiv = new View(this);
        botDiv.setBackgroundColor(0xFFE2DDD2);
        root.addView(botDiv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(this, 1)));

        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(0xFFFFFDF9);
        navBar.setPadding(UiUtils.dp(this, 8), UiUtils.dp(this, 8), UiUtils.dp(this, 8), UiUtils.dp(this, 10));

        navLibrary = makeNavButton("📚 Biblioteca", v -> selectTab(Tab.LIBRARY));
        navNotes = makeNavButton("✎ Notas", v -> selectTab(Tab.NOTES));
        navSettings = makeNavButton("⚙ Lápiz y Ajustes", v -> selectTab(Tab.SETTINGS));

        navBar.addView(navLibrary, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        navBar.addView(navNotes, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        navBar.addView(navSettings, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(navBar);

        setContentView(root);
        selectTab(Tab.LIBRARY);
    }

    private TextView makeNavButton(String label, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setPadding(UiUtils.dp(this, 6), UiUtils.dp(this, 8), UiUtils.dp(this, 6), UiUtils.dp(this, 8));
        tv.setOnClickListener(click);
        return tv;
    }

    private void selectTab(Tab tab) {
        this.activeTab = tab;
        styleNav(navLibrary, tab == Tab.LIBRARY);
        styleNav(navNotes, tab == Tab.NOTES);
        styleNav(navSettings, tab == Tab.SETTINGS);

        if (tab == Tab.LIBRARY) {
            actionButton.setText("+ Importar libro");
            actionButton.setVisibility(View.VISIBLE);
            searchInput.setVisibility(View.VISIBLE);
        } else if (tab == Tab.NOTES) {
            actionButton.setText("+ Nueva nota");
            actionButton.setVisibility(View.VISIBLE);
            searchInput.setVisibility(View.VISIBLE);
        } else {
            actionButton.setVisibility(View.GONE);
            searchInput.setVisibility(View.GONE);
        }
        renderActiveTab();
    }

    private void styleNav(TextView tv, boolean active) {
        if (active) {
            tv.setTextColor(0xFF2E4C6D);
            tv.setTypeface(null, android.graphics.Typeface.BOLD);
            tv.setBackground(UiUtils.roundedBg(0xFFE3ECF5, 16, 0, 0, this));
        } else {
            tv.setTextColor(0xFF625E57);
            tv.setTypeface(null, android.graphics.Typeface.NORMAL);
            tv.setBackgroundColor(0x00000000);
        }
    }

    private void onPrimaryActionClick() {
        if (activeTab == Tab.LIBRARY) {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/pdf",
                    "application/epub+zip",
                    "text/plain",
                    "text/markdown",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.comicbook+zip",
                    "application/x-cbz",
                    "application/zip"
            });
            startActivityForResult(intent, REQ_IMPORT_DOC);
        } else if (activeTab == Tab.NOTES) {
            Models.Note note = new Models.Note();
            note.title = "Nota " + new SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(new Date());
            note.content = "";
            note.paperStyle = Models.PaperStyle.RULED;
            db.saveNote(note);
            openNote(note.id);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT_DOC && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importUriAndOpen(data.getData());
        }
    }

    private void importUriAndOpen(Uri uri) {
        UiUtils.toast(this, "Importando documento…");
        new Thread(() -> {
            try {
                Models.Book book = DocumentImporter.importFromUri(this, uri);
                runOnUiThread(() -> {
                    UiUtils.toast(this, "Agregado: " + book.title);
                    renderActiveTab();
                    openBook(book.id, false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> UiUtils.toast(this, "No se pudo importar: " + e.getMessage()));
            }
        }).start();
    }

    private void renderActiveTab() {
        listContainer.removeAllViews();
        if (activeTab == Tab.LIBRARY) {
            renderLibrary();
        } else if (activeTab == Tab.NOTES) {
            renderNotes();
        } else {
            renderSettings();
        }
    }

    private void renderLibrary() {
        List<Models.Book> books = db.getAllBooks(searchQuery);
        if (books.isEmpty()) {
            listContainer.addView(makeEmptyState(
                    "Tu biblioteca está vacía.\nToca \"+ Importar libro\" para abrir PDF, EPUB, DOCX, Markdown, TXT o cómics CBZ."));
            return;
        }

        for (Models.Book book : books) {
            listContainer.addView(buildBookCard(book));
        }
    }

    private View buildBookCard(Models.Book book) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiUtils.roundedBg(0xFFFFFDF9, 14, 0xFFE2DDD2, 1, this));
        card.setPadding(UiUtils.dp(this, 12), UiUtils.dp(this, 12), UiUtils.dp(this, 12), UiUtils.dp(this, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = UiUtils.dp(this, 10);
        card.setLayoutParams(clp);

        // Cover thumbnail or colored format cover
        FrameLayout coverBox = new FrameLayout(this);
        LinearLayout.LayoutParams covLp = new LinearLayout.LayoutParams(UiUtils.dp(this, 56), UiUtils.dp(this, 76));
        covLp.setMarginEnd(UiUtils.dp(this, 14));
        coverBox.setLayoutParams(covLp);

        boolean coverLoaded = false;
        if (book.coverPath != null && !book.coverPath.isEmpty()) {
            File cf = new File(book.coverPath);
            if (cf.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(cf.getAbsolutePath());
                if (bmp != null) {
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setImageBitmap(bmp);
                    coverBox.addView(iv, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                    coverLoaded = true;
                }
            }
        }
        if (!coverLoaded) {
            coverBox.setBackground(UiUtils.roundedBg(book.format.badgeColor, 8, 0, 0, this));
            TextView fmt = new TextView(this);
            fmt.setText(book.format.label);
            fmt.setTextColor(0xFFFFFFFF);
            fmt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            fmt.setTypeface(null, android.graphics.Typeface.BOLD);
            fmt.setGravity(Gravity.CENTER);
            coverBox.addView(fmt, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        // Info column
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText(book.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(0xFF1F1E1C);
        title.setMaxLines(2);

        String subText = book.format.label + " • " + book.getProgressText();
        if (book.author != null && !book.author.trim().isEmpty()) {
            subText = book.author + " • " + subText;
        }
        TextView sub = new TextView(this);
        sub.setText(subText);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sub.setTextColor(0xFF625E57);
        sub.setPadding(0, UiUtils.dp(this, 3), 0, UiUtils.dp(this, 6));

        // Quick action chips row
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(UiUtils.makeChip(this, "📖 Leer", true, v -> openBook(book.id, false)));
        actions.addView(UiUtils.makeAccentChip(this, "◫ Leer + Notas", false, v -> openBook(book.id, true)));

        info.addView(title);
        info.addView(sub);
        info.addView(actions);

        card.addView(coverBox);
        card.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        card.setOnClickListener(v -> openBook(book.id, false));
        card.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle(book.title)
                    .setItems(new String[]{"Abrir en vista dividida (Libro + Notas)", "Eliminar de la biblioteca"}, (d, which) -> {
                        if (which == 0) {
                            openBook(book.id, true);
                        } else {
                            db.deleteBook(book.id);
                            renderActiveTab();
                        }
                    })
                    .show();
            return true;
        });
        return card;
    }

    private void renderNotes() {
        List<Models.Note> notes = db.getAllNotes(searchQuery);
        if (notes.isEmpty()) {
            listContainer.addView(makeEmptyState(
                    "Aún no tienes notas.\nToca \"+ Nueva nota\" para escribir con lápiz a texto o dibujar libremente."));
            return;
        }

        SimpleDateFormat sdf = new SimpleDateFormat("dd MMM • HH:mm", Locale.getDefault());
        for (Models.Note note : notes) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(UiUtils.roundedBg(0xFFFFFDF7, 14, 0xFFE2DDD2, 1, this));
            card.setPadding(UiUtils.dp(this, 14), UiUtils.dp(this, 12), UiUtils.dp(this, 14), UiUtils.dp(this, 12));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = UiUtils.dp(this, 10);
            card.setLayoutParams(clp);

            TextView title = new TextView(this);
            title.setText(note.title);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setTextColor(0xFF1F1E1C);

            String preview = note.content != null ? note.content.trim().replace("\n", " ") : "";
            if (preview.length() > 110) preview = preview.substring(0, 107) + "…";
            if (preview.isEmpty()) preview = "(Nota con trazos o lista para escribir)";

            TextView body = new TextView(this);
            body.setText(preview);
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            body.setTextColor(0xFF625E57);
            body.setPadding(0, UiUtils.dp(this, 4), 0, UiUtils.dp(this, 6));

            boolean hasDrawings = note.strokesJson != null && note.strokesJson.length() > 4;
            String metaStr = "Papel " + note.paperStyle.label
                    + (hasDrawings ? " • 🎨 Incluye dibujos" : "")
                    + " • " + sdf.format(new Date(note.updatedAt));
            TextView meta = new TextView(this);
            meta.setText(metaStr);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            meta.setTextColor(0xFF8C857B);

            card.addView(title);
            card.addView(body);
            card.addView(meta);

            card.setOnClickListener(v -> openNote(note.id));
            card.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle(note.title)
                        .setMessage("¿Eliminar esta nota?")
                        .setPositiveButton("Eliminar", (d, w) -> {
                            db.deleteNote(note.id);
                            renderActiveTab();
                        })
                        .setNegativeButton("Cancelar", null)
                        .show();
                return true;
            });
            listContainer.addView(card);
        }
    }

    private void renderSettings() {
        int bookCount = db.getAllBooks(null).size();
        int noteCount = db.getAllNotes(null).size();
        boolean hasAndroid14Stylus = Build.VERSION.SDK_INT >= 34;

        listContainer.addView(makeInfoCard(
                "✎ Escritura con Lápiz a Texto",
                "Scripta incluye un motor híbrido para que siempre puedas escribir con lápiz en el renglón:\n\n"
                + "1. Lápiz → Texto (Integrado Offline): Escribe a mano sobre los renglones. Al levantar el lápiz (~850 ms), los trazos se convierten en letra de teclado con diccionario en español (incluye á, é, í, ó, ú, ñ) y barra de sugerencias.\n\n"
                + "2. Lápiz Sistema (Android 14+ / S Pen / Gboard): "
                + (hasAndroid14Stylus
                        ? "COMPATIBLE en este dispositivo (Android API " + Build.VERSION.SDK_INT + "). Permite escribir cursiva e imprenta directo con el motor del sistema."
                        : "Este dispositivo usa Android API " + Build.VERSION.SDK_INT + " (se requiere Android 14+ para modo sistema). Usa el modo Integrado Offline que funciona en cualquier dispositivo.")
                + "\n\n3. Rechazo de palma: Activa 'Solo lápiz' dentro de cualquier nota para apoyar la mano en la pantalla y desplazar con el dedo mientras solo el lápiz escribe."));

        listContainer.addView(makeInfoCard(
                "📚 Formatos Soportados (100% Offline)",
                "• PDF: Renderizado nativo de alta nitidez, zoom, tema oscuro/sepia, marcadores y anotaciones con lápiz sobre cada página.\n"
                + "• EPUB: Navegación por capítulos, tabla de contenido, tipografía, temas, subrayado en colores y cita directa a la nota.\n"
                + "• DOCX (Word): Títulos, negritas, cursivas, listas, tablas e imágenes incrustadas.\n"
                + "• Markdown (.md) y TXT: Lectura formateada con subrayado y citas.\n"
                + "• CBZ (Cómics/Manga): Orden natural de páginas, zoom, anotaciones y modo lectura derecha → izquierda."));

        listContainer.addView(makeInfoCard(
                "💾 Almacenamiento Local y Privacidad",
                "Tus datos nunca salen de tu dispositivo. No requiere cuenta ni conexión a internet.\n\n"
                + "• Libros guardados: " + bookCount + "\n"
                + "• Notas guardadas: " + noteCount + "\n"
                + "• Exportación disponible: PDF (.pdf con dibujos) y Markdown (.md) desde cualquier nota."));
    }

    private View makeInfoCard(String heading, String bodyText) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiUtils.roundedBg(0xFFFFFDF9, 14, 0xFFE2DDD2, 1, this));
        card.setPadding(UiUtils.dp(this, 16), UiUtils.dp(this, 14), UiUtils.dp(this, 16), UiUtils.dp(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiUtils.dp(this, 12);
        card.setLayoutParams(lp);

        TextView h = new TextView(this);
        h.setText(heading);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        h.setTypeface(null, android.graphics.Typeface.BOLD);
        h.setTextColor(0xFF2E4C6D);

        TextView b = new TextView(this);
        b.setText(bodyText);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTextColor(0xFF3A3733);
        b.setLineSpacing(UiUtils.dp(this, 3), 1f);
        b.setPadding(0, UiUtils.dp(this, 8), 0, 0);

        card.addView(h);
        card.addView(b);
        return card;
    }

    private View makeEmptyState(String msg) {
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setTextColor(0xFF625E57);
        tv.setPadding(UiUtils.dp(this, 24), UiUtils.dp(this, 60), UiUtils.dp(this, 24), UiUtils.dp(this, 40));
        return tv;
    }

    private void openBook(long bookId, boolean startSplit) {
        Intent i = new Intent(this, WorkspaceActivity.class);
        i.putExtra(WorkspaceActivity.EXTRA_BOOK_ID, bookId);
        i.putExtra(WorkspaceActivity.EXTRA_START_SPLIT, startSplit);
        startActivity(i);
    }

    private void openNote(long noteId) {
        Intent i = new Intent(this, WorkspaceActivity.class);
        i.putExtra(WorkspaceActivity.EXTRA_NOTE_ID, noteId);
        startActivity(i);
    }
}
