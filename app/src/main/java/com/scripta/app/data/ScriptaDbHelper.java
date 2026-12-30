package com.scripta.app.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * 100% local SQLite storage for Scripta library, notes, bookmarks, highlights, and PDF page ink.
 */
public class ScriptaDbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "scripta_local.db";
    private static final int DB_VERSION = 1;

    private static ScriptaDbHelper instance;

    public static synchronized ScriptaDbHelper getInstance(Context context) {
        if (instance == null) {
            instance = new ScriptaDbHelper(context.getApplicationContext());
        }
        return instance;
    }

    private ScriptaDbHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE books ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "author TEXT,"
                + "format TEXT NOT NULL,"
                + "file_path TEXT NOT NULL,"
                + "cover_path TEXT,"
                + "current_position INTEGER DEFAULT 0,"
                + "scroll_offset INTEGER DEFAULT 0,"
                + "total_units INTEGER DEFAULT 1,"
                + "last_opened_at INTEGER DEFAULT 0,"
                + "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE notes ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "book_id INTEGER DEFAULT 0,"
                + "title TEXT NOT NULL,"
                + "content TEXT,"
                + "strokes_json TEXT,"
                + "page_ref TEXT,"
                + "paper_style TEXT DEFAULT 'RULED',"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE bookmarks ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "book_id INTEGER NOT NULL,"
                + "position_index INTEGER NOT NULL,"
                + "scroll_offset INTEGER DEFAULT 0,"
                + "label TEXT,"
                + "excerpt TEXT,"
                + "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE highlights ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "book_id INTEGER NOT NULL,"
                + "chapter_or_page INTEGER NOT NULL,"
                + "selected_text TEXT NOT NULL,"
                + "color_hex TEXT DEFAULT '#FFF176',"
                + "note_text TEXT,"
                + "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE page_annotations ("
                + "book_id INTEGER NOT NULL,"
                + "page_index INTEGER NOT NULL,"
                + "strokes_json TEXT,"
                + "updated_at INTEGER NOT NULL,"
                + "PRIMARY KEY (book_id, page_index))");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Future migrations
    }

    // ==================== BOOKS ====================

    public long insertBook(Models.Book book) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        if (book.createdAt == 0) book.createdAt = now;
        if (book.lastOpenedAt == 0) book.lastOpenedAt = now;

        ContentValues cv = new ContentValues();
        cv.put("title", book.title);
        cv.put("author", book.author != null ? book.author : "");
        cv.put("format", book.format.name());
        cv.put("file_path", book.filePath);
        cv.put("cover_path", book.coverPath != null ? book.coverPath : "");
        cv.put("current_position", book.currentPosition);
        cv.put("scroll_offset", book.scrollOffset);
        cv.put("total_units", Math.max(1, book.totalUnits));
        cv.put("last_opened_at", book.lastOpenedAt);
        cv.put("created_at", book.createdAt);
        book.id = db.insert("books", null, cv);
        return book.id;
    }

    public List<Models.Book> getAllBooks(String searchQuery) {
        List<Models.Book> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String where = null;
        String[] args = null;
        if (searchQuery != null && !searchQuery.trim().isEmpty()) {
            where = "title LIKE ? OR author LIKE ? OR format LIKE ?";
            String q = "%" + searchQuery.trim() + "%";
            args = new String[]{q, q, q};
        }
        try (Cursor c = db.query("books", null, where, args, null, null, "last_opened_at DESC, id DESC")) {
            while (c.moveToNext()) {
                list.add(bookFromCursor(c));
            }
        }
        return list;
    }

    public Models.Book getBookById(long id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("books", null, "id=?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (c.moveToFirst()) return bookFromCursor(c);
        }
        return null;
    }

    public void updateBookProgress(long bookId, int position, int scrollOffset, int totalUnits) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("current_position", Math.max(0, position));
        cv.put("scroll_offset", Math.max(0, scrollOffset));
        if (totalUnits > 0) cv.put("total_units", totalUnits);
        cv.put("last_opened_at", System.currentTimeMillis());
        db.update("books", cv, "id=?", new String[]{String.valueOf(bookId)});
    }

    public void deleteBook(long bookId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("bookmarks", "book_id=?", new String[]{String.valueOf(bookId)});
        db.delete("highlights", "book_id=?", new String[]{String.valueOf(bookId)});
        db.delete("page_annotations", "book_id=?", new String[]{String.valueOf(bookId)});
        db.delete("books", "id=?", new String[]{String.valueOf(bookId)});
    }

    private Models.Book bookFromCursor(Cursor c) {
        Models.Book b = new Models.Book();
        b.id = c.getLong(c.getColumnIndexOrThrow("id"));
        b.title = c.getString(c.getColumnIndexOrThrow("title"));
        b.author = c.getString(c.getColumnIndexOrThrow("author"));
        b.format = Models.DocumentFormat.fromString(c.getString(c.getColumnIndexOrThrow("format")));
        b.filePath = c.getString(c.getColumnIndexOrThrow("file_path"));
        b.coverPath = c.getString(c.getColumnIndexOrThrow("cover_path"));
        b.currentPosition = c.getInt(c.getColumnIndexOrThrow("current_position"));
        b.scrollOffset = c.getInt(c.getColumnIndexOrThrow("scroll_offset"));
        b.totalUnits = c.getInt(c.getColumnIndexOrThrow("total_units"));
        b.lastOpenedAt = c.getLong(c.getColumnIndexOrThrow("last_opened_at"));
        b.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        return b;
    }

    // ==================== NOTES ====================

    public long saveNote(Models.Note note) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        if (note.createdAt == 0) note.createdAt = now;
        note.updatedAt = now;

        ContentValues cv = new ContentValues();
        cv.put("book_id", note.bookId);
        cv.put("title", note.title != null && !note.title.trim().isEmpty() ? note.title : "Nota sin título");
        cv.put("content", note.content != null ? note.content : "");
        cv.put("strokes_json", note.strokesJson != null ? note.strokesJson : "[]");
        cv.put("page_ref", note.pageRef != null ? note.pageRef : "");
        cv.put("paper_style", note.paperStyle != null ? note.paperStyle.name() : Models.PaperStyle.RULED.name());
        cv.put("updated_at", note.updatedAt);

        if (note.id > 0) {
            db.update("notes", cv, "id=?", new String[]{String.valueOf(note.id)});
        } else {
            cv.put("created_at", note.createdAt);
            note.id = db.insert("notes", null, cv);
        }
        return note.id;
    }

    public List<Models.Note> getAllNotes(String searchQuery) {
        List<Models.Note> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String where = null;
        String[] args = null;
        if (searchQuery != null && !searchQuery.trim().isEmpty()) {
            where = "title LIKE ? OR content LIKE ?";
            String q = "%" + searchQuery.trim() + "%";
            args = new String[]{q, q};
        }
        try (Cursor c = db.query("notes", null, where, args, null, null, "updated_at DESC, id DESC")) {
            while (c.moveToNext()) {
                list.add(noteFromCursor(c));
            }
        }
        return list;
    }

    public Models.Note getNoteById(long noteId) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("notes", null, "id=?", new String[]{String.valueOf(noteId)}, null, null, null)) {
            if (c.moveToFirst()) return noteFromCursor(c);
        }
        return null;
    }

    public Models.Note getOrCreateNoteForBook(Models.Book book) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("notes", null, "book_id=?", new String[]{String.valueOf(book.id)}, null, null, "updated_at DESC", "1")) {
            if (c.moveToFirst()) return noteFromCursor(c);
        }
        Models.Note note = new Models.Note();
        note.bookId = book.id;
        note.title = "Notas: " + book.title;
        note.content = "";
        note.strokesJson = "[]";
        note.paperStyle = Models.PaperStyle.RULED;
        saveNote(note);
        return note;
    }

    public void deleteNote(long noteId) {
        getWritableDatabase().delete("notes", "id=?", new String[]{String.valueOf(noteId)});
    }

    private Models.Note noteFromCursor(Cursor c) {
        Models.Note n = new Models.Note();
        n.id = c.getLong(c.getColumnIndexOrThrow("id"));
        n.bookId = c.getLong(c.getColumnIndexOrThrow("book_id"));
        n.title = c.getString(c.getColumnIndexOrThrow("title"));
        n.content = c.getString(c.getColumnIndexOrThrow("content"));
        n.strokesJson = c.getString(c.getColumnIndexOrThrow("strokes_json"));
        n.pageRef = c.getString(c.getColumnIndexOrThrow("page_ref"));
        n.paperStyle = Models.PaperStyle.fromString(c.getString(c.getColumnIndexOrThrow("paper_style")));
        n.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        n.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        return n;
    }

    // ==================== BOOKMARKS ====================

    public long insertBookmark(Models.Bookmark bm) {
        SQLiteDatabase db = getWritableDatabase();
        if (bm.createdAt == 0) bm.createdAt = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("book_id", bm.bookId);
        cv.put("position_index", bm.positionIndex);
        cv.put("scroll_offset", bm.scrollOffset);
        cv.put("label", bm.label != null ? bm.label : "");
        cv.put("excerpt", bm.excerpt != null ? bm.excerpt : "");
        cv.put("created_at", bm.createdAt);
        bm.id = db.insert("bookmarks", null, cv);
        return bm.id;
    }

    public List<Models.Bookmark> getBookmarksForBook(long bookId) {
        List<Models.Bookmark> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("bookmarks", null, "book_id=?", new String[]{String.valueOf(bookId)},
                null, null, "position_index ASC, created_at DESC")) {
            while (c.moveToNext()) {
                Models.Bookmark bm = new Models.Bookmark();
                bm.id = c.getLong(c.getColumnIndexOrThrow("id"));
                bm.bookId = c.getLong(c.getColumnIndexOrThrow("book_id"));
                bm.positionIndex = c.getInt(c.getColumnIndexOrThrow("position_index"));
                bm.scrollOffset = c.getInt(c.getColumnIndexOrThrow("scroll_offset"));
                bm.label = c.getString(c.getColumnIndexOrThrow("label"));
                bm.excerpt = c.getString(c.getColumnIndexOrThrow("excerpt"));
                bm.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
                list.add(bm);
            }
        }
        return list;
    }

    public void deleteBookmark(long bookmarkId) {
        getWritableDatabase().delete("bookmarks", "id=?", new String[]{String.valueOf(bookmarkId)});
    }

    // ==================== HIGHLIGHTS ====================

    public long insertHighlight(Models.Highlight hl) {
        SQLiteDatabase db = getWritableDatabase();
        if (hl.createdAt == 0) hl.createdAt = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("book_id", hl.bookId);
        cv.put("chapter_or_page", hl.chapterOrPage);
        cv.put("selected_text", hl.selectedText);
        cv.put("color_hex", hl.colorHex != null ? hl.colorHex : "#FFF176");
        cv.put("note_text", hl.noteText != null ? hl.noteText : "");
        cv.put("created_at", hl.createdAt);
        hl.id = db.insert("highlights", null, cv);
        return hl.id;
    }

    public List<Models.Highlight> getHighlightsForBook(long bookId) {
        List<Models.Highlight> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("highlights", null, "book_id=?", new String[]{String.valueOf(bookId)},
                null, null, "chapter_or_page ASC, created_at DESC")) {
            while (c.moveToNext()) {
                Models.Highlight hl = new Models.Highlight();
                hl.id = c.getLong(c.getColumnIndexOrThrow("id"));
                hl.bookId = c.getLong(c.getColumnIndexOrThrow("book_id"));
                hl.chapterOrPage = c.getInt(c.getColumnIndexOrThrow("chapter_or_page"));
                hl.selectedText = c.getString(c.getColumnIndexOrThrow("selected_text"));
                hl.colorHex = c.getString(c.getColumnIndexOrThrow("color_hex"));
                hl.noteText = c.getString(c.getColumnIndexOrThrow("note_text"));
                hl.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
                list.add(hl);
            }
        }
        return list;
    }

    public void deleteHighlight(long highlightId) {
        getWritableDatabase().delete("highlights", "id=?", new String[]{String.valueOf(highlightId)});
    }

    // ==================== PDF / CBZ PAGE INK ANNOTATIONS ====================

    public void savePageAnnotation(long bookId, int pageIndex, String strokesJson) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("book_id", bookId);
        cv.put("page_index", pageIndex);
        cv.put("strokes_json", strokesJson != null ? strokesJson : "[]");
        cv.put("updated_at", System.currentTimeMillis());
        db.insertWithOnConflict("page_annotations", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public String getPageAnnotation(long bookId, int pageIndex) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.query("page_annotations", new String[]{"strokes_json"},
                "book_id=? AND page_index=?",
                new String[]{String.valueOf(bookId), String.valueOf(pageIndex)},
                null, null, null)) {
            if (c.moveToFirst()) return c.getString(0);
        }
        return "[]";
    }
}
