package com.scripta.app;

import com.scripta.app.data.Models;
import com.scripta.app.export.MarkdownExporter;
import com.scripta.app.handwriting.HandwritingEngine;
import com.scripta.app.handwriting.HandwritingRecognizer;
import com.scripta.app.handwriting.SpanishDictionary;
import com.scripta.app.parser.CbzParser;
import com.scripta.app.parser.DocxParser;
import com.scripta.app.parser.EpubParser;
import com.scripta.app.parser.MarkdownRenderer;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Pure JVM test suite verifying Scripta parsers, exporters, dictionary, and handwriting engine v2.
 */
public class ScriptaUnitTest {

    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        testMarkdownRenderer();
        testCbzParser();
        testEpubParser();
        testDocxParser();
        testSpanishDictionary();
        testHandwritingYoAndElAndWords();
        testMarkdownExporter();
        System.out.println("ALL " + passed + " TESTS PASSED!");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
        passed++;
    }

    private static void testMarkdownRenderer() {
        String html = MarkdownRenderer.markdownToHtml(
                "# Título\n\nTexto en **negrita** y *cursiva* con `código`.\n\n> Una cita\n\n- Uno\n- Dos\n");
        assertTrue(html.contains("<h1>Título</h1>"), "Markdown H1");
        assertTrue(html.contains("<strong>negrita</strong>"), "Markdown bold");
        assertTrue(html.contains("<em>cursiva</em>"), "Markdown italic");
        assertTrue(html.contains("<code>código</code>"), "Markdown inline code");
        assertTrue(html.contains("<blockquote>"), "Markdown blockquote");
        assertTrue(html.contains("<li>Uno</li>"), "Markdown list");
    }

    private static void testCbzParser() throws Exception {
        File tmp = Files.createTempFile("test_comic", ".cbz").toFile();
        tmp.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tmp))) {
            addZipEntry(zos, "page_10.jpg", "img10");
            addZipEntry(zos, "page_2.jpg", "img2");
            addZipEntry(zos, "page_1.png", "img1");
            addZipEntry(zos, "__MACOSX/page_1.png", "junk");
        }
        List<String> pages = CbzParser.listImageEntries(tmp);
        assertTrue(pages.size() == 3, "CBZ ignores __MACOSX and finds 3 images");
        assertTrue("page_1.png".equals(pages.get(0)), "CBZ natural order #1");
        assertTrue("page_2.jpg".equals(pages.get(1)), "CBZ natural order #2");
        assertTrue("page_10.jpg".equals(pages.get(2)), "CBZ natural order #3");
    }

    private static void testEpubParser() throws Exception {
        File tmp = Files.createTempFile("test_book", ".epub").toFile();
        tmp.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tmp))) {
            addZipEntry(zos, "META-INF/container.xml",
                    "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>");
            addZipEntry(zos, "OEBPS/content.opf",
                    "<package><metadata><dc:title>Libro Prueba</dc:title><dc:creator>Autor Test</dc:creator></metadata>"
                    + "<manifest><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>"
                    + "<item id=\"c1\" href=\"c1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                    + "<spine><itemref idref=\"c1\"/></spine></package>");
            addZipEntry(zos, "OEBPS/toc.ncx",
                    "<ncx><navMap><navPoint><navLabel><text>Inicio</text></navLabel><content src=\"c1.xhtml\"/></navPoint></navMap></ncx>");
            addZipEntry(zos, "OEBPS/c1.xhtml", "<html><body><p>Hola mundo EPUB</p></body></html>");
        }
        EpubParser.EpubBook book = EpubParser.parseMetadataAndChapters(tmp);
        assertTrue("Libro Prueba".equals(book.title), "EPUB title parsed");
        assertTrue("Autor Test".equals(book.author), "EPUB author parsed");
        assertTrue(book.chapters.size() == 1 && "Inicio".equals(book.chapters.get(0).title), "EPUB TOC chapter parsed");
        String body = EpubParser.readChapterBodyHtml(tmp, book.chapters.get(0).zipPath);
        assertTrue(body.contains("Hola mundo EPUB"), "EPUB chapter body parsed");
    }

    private static void testDocxParser() throws Exception {
        File tmp = Files.createTempFile("test_doc", ".docx").toFile();
        tmp.deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tmp))) {
            addZipEntry(zos, "word/document.xml",
                    "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
                    + "<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>Capítulo Uno</w:t></w:r></w:p>"
                    + "<w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Importante</w:t></w:r></w:p>"
                    + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Columna</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
                    + "</w:body></w:document>");
        }
        DocxParser.DocxResult res = DocxParser.parseToHtml(tmp, null);
        assertTrue(res.bodyHtml.contains("<h1>Capítulo Uno</h1>"), "DOCX heading parsed");
        assertTrue(res.bodyHtml.contains("<strong>Importante</strong>"), "DOCX bold run parsed");
        assertTrue(res.bodyHtml.contains("<table>"), "DOCX table parsed");
    }

    private static void testSpanishDictionary() {
        SpanishDictionary dict = new SpanishDictionary();
        List<String> lapiz = dict.suggest("lapiz", 3);
        assertTrue(lapiz.contains("lápiz"), "SpanishDictionary accents lapiz -> lápiz");
        List<String> hola = dict.suggest("Ho1a", 3);
        assertTrue(hola.contains("Hola"), "SpanishDictionary fixes visual confusion Ho1a -> Hola");
    }

    private static void testHandwritingYoAndElAndWords() {
        HandwritingEngine engine = new HandwritingEngine();
        engine.setInputMode(HandwritingRecognizer.InputMode.LETTERS);

        // 1. "Yo" — 2-stroke Y + small lowercase 'o' (slight tail on top) -> MUST be "Yo", NEVER "Y6"!
        List<List<float[]>> yoStrokes = new ArrayList<>();
        // Y: left arm to center, right arm through center down
        yoStrokes.add(pts(new float[][]{{40,30},{70,78}}));
        yoStrokes.add(pts(new float[][]{{102,30},{70,78},{68,132}}));
        // small 'o' sitting in lower half (y=80..132) with slight tail
        yoStrokes.add(pts(new float[][]{{142,82},{120,94},{118,118},{138,132},{160,120},{160,94},{140,82},{148,80}}));
        HandwritingEngine.RecognitionResult yoRes = engine.recognizePointLists(yoStrokes);
        System.out.println("Test 'Yo' -> " + yoRes.primaryText + " | " + yoRes.suggestions);
        assertTrue("Yo".equalsIgnoreCase(yoRes.primaryText),
                "Handwriting 'Yo' recognized accurately (got: " + yoRes.primaryText + ", " + yoRes.suggestions + ")");

        // 2. "El" — 4-stroke E whose bars come very close to 'l' -> MUST be "El", NEVER "E"!
        List<List<float[]>> elStrokes = new ArrayList<>();
        // E spine + 3 bars (x=40..104)
        elStrokes.add(pts(new float[][]{{42,30},{42,130}}));
        elStrokes.add(pts(new float[][]{{42,32},{104,32}}));
        elStrokes.add(pts(new float[][]{{42,80},{94,80}}));
        elStrokes.add(pts(new float[][]{{42,128},{106,128}}));
        // 'l' right next to E (x=114..116, very close, even slightly inside overhang if slanted!)
        elStrokes.add(pts(new float[][]{{118,28},{114,130}}));
        HandwritingEngine.RecognitionResult elRes = engine.recognizePointLists(elStrokes);
        System.out.println("Test 'El' (4-stroke E + l) -> " + elRes.primaryText + " | " + elRes.suggestions);
        assertTrue("El".equalsIgnoreCase(elRes.primaryText),
                "Handwriting 'El' keeps both letters (got: " + elRes.primaryText + ", " + elRes.suggestions + ")");

        // 3. "El" — 2-stroke E (backwards/box + mid) + vertical 'l'
        List<List<float[]>> el2Strokes = new ArrayList<>();
        el2Strokes.add(pts(new float[][]{{100,30},{42,30},{42,128},{102,128}}));
        el2Strokes.add(pts(new float[][]{{42,80},{92,80}}));
        el2Strokes.add(pts(new float[][]{{120,28},{120,130}}));
        HandwritingEngine.RecognitionResult el2Res = engine.recognizePointLists(el2Strokes);
        System.out.println("Test 'El' (2-stroke E + l) -> " + el2Res.primaryText + " | " + el2Res.suggestions);
        assertTrue("El".equalsIgnoreCase(el2Res.primaryText),
                "Handwriting 'El' 2-stroke variant (got: " + el2Res.primaryText + ", " + el2Res.suggestions + ")");

        // 4. "Hola" — H + o + l + a
        List<List<float[]>> holaStrokes = new ArrayList<>();
        // H (x=30..85, y=30..130)
        holaStrokes.add(pts(new float[][]{{30,30},{30,130}}));
        holaStrokes.add(pts(new float[][]{{82,30},{82,130}}));
        holaStrokes.add(pts(new float[][]{{30,80},{82,80}}));
        // o (x=104..148, y=78..130)
        holaStrokes.add(pts(new float[][]{{126,78},{104,92},{104,116},{126,130},{148,116},{148,92},{126,78}}));
        // l (x=168, y=28..130)
        holaStrokes.add(pts(new float[][]{{168,28},{168,130}}));
        // a (x=188..236, y=78..130)
        holaStrokes.add(pts(new float[][]{{230,90},{210,78},{190,94},{190,118},{212,130},{232,114},{232,86},{234,130}}));
        HandwritingEngine.RecognitionResult holaRes = engine.recognizePointLists(holaStrokes);
        System.out.println("Test 'Hola' -> " + holaRes.primaryText + " | " + holaRes.suggestions);
        assertTrue("Hola".equalsIgnoreCase(holaRes.primaryText),
                "Handwriting 'Hola' recognized (got: " + holaRes.primaryText + ", " + holaRes.suggestions + ")");

        // 5. 'ñ' with overhead tilde
        List<List<float[]>> nStrokes = new ArrayList<>();
        nStrokes.add(pts(new float[][]{{110,105},{110,160},{110,120},{135,102},{155,115},{158,160}}));
        nStrokes.add(pts(new float[][]{{115,82},{135,76},{155,82}}));
        HandwritingEngine.RecognitionResult nRes = engine.recognizePointLists(nStrokes);
        System.out.println("Test 'ñ' -> " + nRes.primaryText + " | " + nRes.suggestions);
        assertTrue("ñ".equals(nRes.primaryText) || nRes.suggestions.contains("ñ"),
                "Handwriting 'ñ' recognized (got: " + nRes.primaryText + ", " + nRes.suggestions + ")");

        // 6. NUMBERS mode ('6') works when explicitly enabled
        engine.setInputMode(HandwritingRecognizer.InputMode.NUMBERS);
        List<List<float[]>> sixStrokes = Collections.singletonList(
                pts(new float[][]{{68,12},{36,24},{20,60},{36,92},{72,84},{74,56},{46,48},{22,60}}));
        HandwritingEngine.RecognitionResult sixRes = engine.recognizePointLists(sixStrokes);
        System.out.println("Test '6' (NUMBERS) -> " + sixRes.primaryText);
        assertTrue("6".equals(sixRes.primaryText), "NUMBERS mode recognizes 6 (got: " + sixRes.primaryText + ")");
    }

    private static void testMarkdownExporter() {
        Models.Note note = new Models.Note();
        note.title = "Apuntes de prueba";
        note.content = "Idea principal del capítulo.";
        Models.Book book = new Models.Book();
        book.title = "Don Quijote";
        book.author = "Cervantes";
        book.format = Models.DocumentFormat.EPUB;
        Models.Highlight hl = new Models.Highlight();
        hl.selectedText = "En un lugar de la Mancha";
        String md = MarkdownExporter.buildMarkdown(note, book, Collections.singletonList(hl));
        assertTrue(md.contains("# Apuntes de prueba"), "MarkdownExporter title");
        assertTrue(md.contains("Don Quijote"), "MarkdownExporter book metadata");
        assertTrue(md.contains("> En un lugar de la Mancha"), "MarkdownExporter highlight quote");
    }

    private static List<float[]> pts(float[][] arr) {
        List<float[]> list = new ArrayList<>(arr.length);
        list.addAll(Arrays.asList(arr));
        return list;
    }

    private static void addZipEntry(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
