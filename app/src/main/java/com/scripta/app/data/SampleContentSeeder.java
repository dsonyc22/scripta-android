package com.scripta.app.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.scripta.app.parser.DocumentImporter;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Seeds a Spanish quick-start guide (Markdown), a sample 2-chapter EPUB book, and a welcome note
 * on first run so the user can test every feature immediately after installing the APK.
 */
public final class SampleContentSeeder {

    private static final String PREFS = "scripta_prefs";
    private static final String KEY_SEEDED = "seeded_v1";

    private SampleContentSeeder() {}

    public static void seedIfNeeded(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(KEY_SEEDED, false)) return;

        try {
            File booksDir = new File(context.getFilesDir(), "books");
            if (!booksDir.exists()) booksDir.mkdirs();

            // 1. Sample Markdown Quick-Start Guide
            File guideFile = new File(booksDir, "Guia_Rapida_Scripta.md");
            String guideContent =
                    "# Bienvenido a Scripta\n\n"
                    + "Tu espacio 100% local y sin conexión para **leer libros** y **tomar notas con lápiz**.\n\n"
                    + "## 1. Lápiz a Texto en el Renglón\n\n"
                    + "Al abrir cualquier nota verás 4 modos en la barra superior:\n\n"
                    + "- **Lápiz → Texto (Integrado)**: Escribe a mano sobre los renglones y, al levantar el lápiz una fracción de segundo, tus trazos se convierten automáticamente en letra de teclado con sugerencias en español.\n"
                    + "- **Lápiz Sistema (Android 14+ / S Pen / Gboard)**: Usa directamente el motor de escritura a mano de tu tablet o celular en cada renglón.\n"
                    + "- **Dibujo Libre**: Alterna con un toque para dibujar esquemas, subrayados, fórmulas o diagramas.\n"
                    + "- **Teclado**: Edición tradicional con el teclado en pantalla o físico.\n\n"
                    + "## 2. Lectura Multiformato + Vista Dividida\n\n"
                    + "Importa archivos **PDF, EPUB, DOCX, Markdown (.md), TXT y cómics CBZ**. "
                    + "Toca el botón **Dividida** en la parte superior para leer tu libro a la izquierda mientras tomas notas a la derecha.\n\n"
                    + "> Consejo: Selecciona cualquier frase en un libro EPUB, DOCX o Markdown y toca **Subrayar** o **Citar en nota** para enviarla directo a tu cuaderno.\n\n"
                    + "## 3. Exportación Local\n\n"
                    + "Exporta tus apuntes (incluyendo dibujos hechos a mano) a **PDF** o **Markdown (.md)** cuando quieras.\n";
            try (FileOutputStream fos = new FileOutputStream(guideFile)) {
                fos.write(guideContent.getBytes(StandardCharsets.UTF_8));
            }
            Models.Book guideBook = DocumentImporter.registerLocalFile(
                    context, guideFile, "Guía Rápida de Scripta", Models.DocumentFormat.MD);

            // 2. Sample 2-chapter EPUB book
            File epubFile = new File(booksDir, "Cuaderno_de_Lectura_Ejemplo.epub");
            createSampleEpub(epubFile);
            DocumentImporter.registerLocalFile(
                    context, epubFile, "El Arte de Tomar Notas", Models.DocumentFormat.EPUB);

            // 3. Welcome Note linked to the Guide
            Models.Note welcomeNote = new Models.Note();
            welcomeNote.bookId = guideBook.id;
            welcomeNote.title = "Mis primeras notas con lápiz";
            welcomeNote.paperStyle = Models.PaperStyle.RULED;
            welcomeNote.content =
                    "Prueba escribir aquí con tu lápiz:\n"
                    + "- Activa 'Lápiz → Texto' para convertir tu escritura a mano en letra de teclado.\n"
                    + "- Usa 'Dibujo libre' para bocetos o esquemas.\n"
                    + "- Toca 'Exportar' para guardar en PDF o Markdown.\n";
            ScriptaDbHelper.getInstance(context).saveNote(welcomeNote);

            prefs.edit().putBoolean(KEY_SEEDED, true).apply();
        } catch (Exception ignored) {
        }
    }

    private static void createSampleEpub(File epubFile) throws Exception {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(epubFile))) {
            writeZipText(zos, "mimetype", "application/epub+zip");
            writeZipText(zos, "META-INF/container.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                    + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles>"
                    + "</container>");
            writeZipText(zos, "OEBPS/content.opf",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\">"
                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                    + "<dc:title>El Arte de Tomar Notas</dc:title>"
                    + "<dc:creator>Biblioteca Scripta</dc:creator>"
                    + "<dc:language>es</dc:language>"
                    + "</metadata>"
                    + "<manifest>"
                    + "<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>"
                    + "<item id=\"ch1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>"
                    + "<item id=\"ch2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/>"
                    + "</manifest>"
                    + "<spine toc=\"ncx\"><itemref idref=\"ch1\"/><itemref idref=\"ch2\"/></spine>"
                    + "</package>");
            writeZipText(zos, "OEBPS/toc.ncx",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">"
                    + "<navMap>"
                    + "<navPoint id=\"n1\" playOrder=\"1\"><navLabel><text>Capítulo 1: Leer activamente</text></navLabel><content src=\"ch1.xhtml\"/></navPoint>"
                    + "<navPoint id=\"n2\" playOrder=\"2\"><navLabel><text>Capítulo 2: Del lápiz a las ideas</text></navLabel><content src=\"ch2.xhtml\"/></navPoint>"
                    + "</navMap></ncx>");
            writeZipText(zos, "OEBPS/ch1.xhtml",
                    "<html><body><h1>Capítulo 1: Leer activamente</h1>"
                    + "<p>Leer con un cuaderno al lado transforma un libro pasivo en una conversación viva. "
                    + "Cuando subrayas una frase clave y anotas por qué te resonó, retienes mucho mejor las ideas principales.</p>"
                    + "<blockquote>La escritura es la pintura de la voz y la arquitectura del pensamiento.</blockquote>"
                    + "<p>Prueba seleccionar cualquier oración de este capítulo para subrayarla en color o enviarla como cita directa a tu nota lateral.</p>"
                    + "</body></html>");
            writeZipText(zos, "OEBPS/ch2.xhtml",
                    "<html><body><h1>Capítulo 2: Del lápiz a las ideas</h1>"
                    + "<p>Escribir a mano activa áreas de la memoria que el teclado por sí solo no estimula. "
                    + "Al combinar la naturalidad del lápiz óptico con texto limpio y buscable en el renglón, obtienes lo mejor de ambos mundos.</p>"
                    + "<p>Puedes agregar marcadores en cualquier capítulo usando el botón de marcador en la barra superior.</p>"
                    + "</body></html>");
        }
    }

    private static void writeZipText(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
