package com.scripta.app.parser;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import com.scripta.app.data.Models;
import com.scripta.app.data.ScriptaDbHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

/**
 * Imports PDF, EPUB, TXT, MD, DOCX, and CBZ files via Android SAF into private local storage,
 * extracts metadata and covers, and registers them in SQLite.
 */
public class DocumentImporter {

    public static Models.Book importFromUri(Context context, Uri uri) throws Exception {
        String displayName = resolveDisplayName(context, uri);
        if (displayName == null || displayName.trim().isEmpty()) {
            displayName = "Documento_" + System.currentTimeMillis() + ".txt";
        }
        Models.DocumentFormat format = detectFormat(context, uri, displayName);

        File booksDir = new File(context.getFilesDir(), "books");
        if (!booksDir.exists()) booksDir.mkdirs();

        String safeName = System.currentTimeMillis() + "_" + displayName.replaceAll("[^a-zA-Z0-9._-]", "_");
        File destFile = new File(booksDir, safeName);

        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(destFile)) {
            if (in == null) throw new IllegalArgumentException("No se pudo abrir el archivo seleccionado.");
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
        }

        return registerLocalFile(context, destFile, stripExtension(displayName), format);
    }

    public static Models.Book registerLocalFile(
            Context context,
            File file,
            String fallbackTitle,
            Models.DocumentFormat format) {

        Models.Book book = new Models.Book();
        book.title = fallbackTitle != null && !fallbackTitle.trim().isEmpty() ? fallbackTitle.trim() : file.getName();
        book.author = "";
        book.format = format;
        book.filePath = file.getAbsolutePath();
        book.totalUnits = 1;

        File coversDir = new File(context.getFilesDir(), "covers");
        if (!coversDir.exists()) coversDir.mkdirs();

        try {
            if (format == Models.DocumentFormat.PDF) {
                try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                     PdfRenderer renderer = new PdfRenderer(pfd)) {
                    book.totalUnits = Math.max(1, renderer.getPageCount());
                    if (renderer.getPageCount() > 0) {
                        try (PdfRenderer.Page page = renderer.openPage(0)) {
                            int w = 240;
                            int h = Math.max(240, (int) (w * ((float) page.getHeight() / Math.max(1, page.getWidth()))));
                            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                            bmp.eraseColor(0xFFFFFFFF);
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            File coverFile = new File(coversDir, "cover_" + System.currentTimeMillis() + ".png");
                            try (FileOutputStream fos = new FileOutputStream(coverFile)) {
                                bmp.compress(Bitmap.CompressFormat.PNG, 85, fos);
                            }
                            bmp.recycle();
                            book.coverPath = coverFile.getAbsolutePath();
                        }
                    }
                }
            } else if (format == Models.DocumentFormat.EPUB) {
                EpubParser.EpubBook epub = EpubParser.parseMetadataAndChapters(file);
                if (epub.title != null && !epub.title.isEmpty()) book.title = epub.title;
                if (epub.author != null && !epub.author.isEmpty()) book.author = epub.author;
                book.totalUnits = Math.max(1, epub.chapters.size());
                if (epub.coverZipPath != null) {
                    byte[] coverBytes = EpubParser.readEntryBytes(file, epub.coverZipPath);
                    if (coverBytes != null) {
                        saveThumbnailBytes(coverBytes, coversDir, book);
                    }
                }
            } else if (format == Models.DocumentFormat.CBZ) {
                List<String> pages = CbzParser.listImageEntries(file);
                book.totalUnits = Math.max(1, pages.size());
                if (!pages.isEmpty()) {
                    byte[] firstPage = CbzParser.readPageBytes(file, pages.get(0));
                    if (firstPage != null) {
                        saveThumbnailBytes(firstPage, coversDir, book);
                    }
                }
            } else if (format == Models.DocumentFormat.DOCX) {
                DocxParser.DocxResult res = DocxParser.parseToHtml(file, null);
                if (res.title != null && !res.title.isEmpty()) book.title = res.title;
                book.totalUnits = 1;
            }
        } catch (Exception ignored) {
            // Keep safe fallback metadata
        }

        ScriptaDbHelper.getInstance(context).insertBook(book);
        return book;
    }

    private static void saveThumbnailBytes(byte[] raw, File coversDir, Models.Book book) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            int sample = 1;
            while (opts.outWidth / sample > 480) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bmp != null) {
                File coverFile = new File(coversDir, "cover_" + System.currentTimeMillis() + ".jpg");
                try (FileOutputStream fos = new FileOutputStream(coverFile)) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos);
                }
                bmp.recycle();
                book.coverPath = coverFile.getAbsolutePath();
            }
        } catch (Exception ignored) {
        }
    }

    private static Models.DocumentFormat detectFormat(Context ctx, Uri uri, String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".pdf")) return Models.DocumentFormat.PDF;
        if (lower.endsWith(".epub")) return Models.DocumentFormat.EPUB;
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return Models.DocumentFormat.MD;
        if (lower.endsWith(".docx")) return Models.DocumentFormat.DOCX;
        if (lower.endsWith(".cbz")) return Models.DocumentFormat.CBZ;
        if (lower.endsWith(".txt")) return Models.DocumentFormat.TXT;

        String mime = ctx.getContentResolver().getType(uri);
        if (mime != null) {
            if (mime.contains("pdf")) return Models.DocumentFormat.PDF;
            if (mime.contains("epub")) return Models.DocumentFormat.EPUB;
            if (mime.contains("wordprocessingml")) return Models.DocumentFormat.DOCX;
            if (mime.contains("comicbook") || mime.contains("cbz")) return Models.DocumentFormat.CBZ;
            if (mime.contains("markdown")) return Models.DocumentFormat.MD;
        }
        return Models.DocumentFormat.TXT;
    }

    private static String resolveDisplayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {
        }
        String path = uri.getLastPathSegment();
        if (path != null && path.contains("/")) {
            path = path.substring(path.lastIndexOf('/') + 1);
        }
        return path;
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
