package com.daohuo.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Local receipt ledger. All quantity changes and validations share a transaction. */
public class ReceiptStore extends SQLiteOpenHelper {
    public static final long MAX_QUANTITY = 1_000_000_000L;
    public static class Task {
        public long id;
        public String name;
        public boolean finished;
    }
    public static class Event {
        public long id, qty;
        public String productId, code, kind, time;
        public String scanIssue;
        public boolean undone;
    }

    public ReceiptStore(Context context) { super(context, "receipt.db", null, 2); }
    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tasks (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, hash TEXT NOT NULL UNIQUE, finished INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE products (task_id INTEGER NOT NULL REFERENCES tasks(id), id TEXT NOT NULL, name TEXT NOT NULL, sku TEXT, barcode TEXT, price TEXT, price_label TEXT, unit TEXT, document TEXT, sheet TEXT, source_row INTEGER NOT NULL, expected INTEGER NOT NULL CHECK(expected BETWEEN 0 AND 1000000000), PRIMARY KEY(task_id,id))");
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, task_id INTEGER NOT NULL REFERENCES tasks(id), product_id TEXT, code TEXT, qty INTEGER NOT NULL CHECK(qty BETWEEN -1000000000 AND 1000000000), kind TEXT NOT NULL CHECK(kind IN ('matched','pending','outside','adjust')), time TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')), undone INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(task_id,product_id) REFERENCES products(task_id,id))");
        db.execSQL("CREATE INDEX event_product ON events(task_id,product_id,undone)");
        addScanIssue(db);
    }
    private void addScanIssue(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE events ADD COLUMN scan_issue TEXT NOT NULL DEFAULT ''");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) { addScanIssue(db); return; }
        // Never drop a user's receipt history to resolve an unsupported migration.
        throw new IllegalStateException("不支持的数据库升级，请保留原数据");
    }

    public List<Task> tasks() {
        List<Task> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,name,finished FROM tasks ORDER BY id DESC", null)) {
            while (c.moveToNext()) {
                Task t = new Task(); t.id = c.getLong(0); t.name = c.getString(1); t.finished = c.getInt(2) != 0;
                result.add(t);
            }
        }
        return result;
    }

    /** Returns -1 when this exact imported document is not present. */
    public long taskByHash(String hash) {
        required(hash, "文件标识");
        return findTask(getReadableDatabase(), hash);
    }
    private long findTask(SQLiteDatabase db, String hash) {
        try (Cursor c = db.rawQuery("SELECT id FROM tasks WHERE hash=?", new String[]{hash})) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    public long importTask(String name, String hash, List<Product> products) {
        required(name, "任务名称"); required(hash, "文件标识");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long existing = findTask(db, hash);
            if (existing != -1) { db.setTransactionSuccessful(); return existing; }
            if (products == null || products.isEmpty() || products.size() > 50000)
                throw new IllegalArgumentException("单据明细应为1至50000行");
            Set<String> ids = new HashSet<>();
            ContentValues values = new ContentValues();
            values.put("name", name); values.put("hash", hash);
            long task = db.insertOrThrow("tasks", null, values);
            for (Product p : products) {
                if (p == null) throw new IllegalArgumentException("商品不可为空");
                required(p.id, "商品行标识"); required(p.name, "商品名称"); quantity(p.expected, true);
                if (!ids.add(p.id)) throw new IllegalArgumentException("商品行标识重复");
                values.clear();
                values.put("task_id", task); values.put("id", p.id); values.put("name", p.name);
                values.put("sku", p.sku); values.put("barcode", p.barcode); values.put("price", p.price);
                values.put("price_label", p.priceLabel); values.put("unit", p.unit); values.put("document", p.document);
                values.put("sheet", p.sheet); values.put("source_row", p.sourceRow); values.put("expected", p.expected);
                db.insertOrThrow("products", null, values);
            }
            db.setTransactionSuccessful();
            return task;
        } finally { db.endTransaction(); }
    }

    public List<Product> products(long taskId) {
        List<Product> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,name,sku,barcode,price,price_label,unit,document,sheet,source_row,expected FROM products WHERE task_id=? ORDER BY rowid", args(taskId))) {
            while (c.moveToNext()) {
                Product p = new Product();
                p.id = c.getString(0); p.name = c.getString(1); p.sku = c.getString(2); p.barcode = c.getString(3);
                p.price = c.getString(4); p.priceLabel = c.getString(5); p.unit = c.getString(6);
                p.document = c.getString(7); p.sheet = c.getString(8); p.sourceRow = c.getInt(9); p.expected = c.getLong(10);
                result.add(p);
            }
        }
        return result;
    }
    public long received(long taskId, String productId) {
        required(productId, "商品行标识");
        return total(getReadableDatabase(), taskId, productId);
    }
    private long total(SQLiteDatabase db, long task, String product) {
        try (Cursor c = db.rawQuery("SELECT COALESCE(SUM(qty),0) FROM events WHERE task_id=? AND product_id=? AND undone=0 AND kind IN ('matched','adjust')", new String[]{Long.toString(task), product})) {
            c.moveToFirst(); return c.getLong(0);
        }
    }

    public long record(long taskId, String productId, String code, long qty) {
        return record(taskId, productId, code, qty, "");
    }
    public long record(long taskId, String productId, String code, long qty, String scanIssue) {
        quantity(qty, false);
        if (productId != null && productId.isEmpty()) productId = null;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            requireTask(db, taskId);
            if (productId != null) {
                requireProduct(db, taskId, productId);
                quantity(total(db, taskId, productId) + qty, true);
            }
            long id = insertEvent(db, taskId, productId, code, qty, productId == null ? "pending" : "matched", scanIssue);
            db.setTransactionSuccessful(); return id;
        } finally { db.endTransaction(); }
    }
    public void setTotal(long taskId, String productId, long newTotal) {
        quantity(newTotal, true);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            requireProduct(db, taskId, productId);
            long delta = newTotal - total(db, taskId, productId);
            if (delta != 0) insertEvent(db, taskId, productId, null, delta, "adjust", "");
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    private long insertEvent(SQLiteDatabase db, long task, String product, String code, long qty, String kind, String scanIssue) {
        ContentValues v = new ContentValues();
        v.put("task_id", task); v.put("product_id", product); v.put("code", code); v.put("qty", qty); v.put("kind", kind);
        v.put("scan_issue", scanIssue);
        return db.insertOrThrow("events", null, v);
    }

    public List<Event> events(long taskId) {
        List<Event> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,qty,product_id,code,kind,time,undone,scan_issue FROM events WHERE task_id=? ORDER BY id DESC", args(taskId))) {
            while (c.moveToNext()) result.add(event(c));
        }
        return result;
    }
    private Event event(Cursor c) {
        Event e = new Event(); e.id = c.getLong(0); e.qty = c.getLong(1); e.productId = c.getString(2);
        e.code = c.getString(3); e.kind = c.getString(4); e.time = c.getString(5); e.undone = c.getInt(6) != 0;
        e.scanIssue = c.getString(7);
        return e;
    }
    private Cursor eventCursor(SQLiteDatabase db, long id) {
        Cursor c = db.rawQuery("SELECT id,qty,product_id,code,kind,time,undone,scan_issue,task_id FROM events WHERE id=?", args(id));
        if (!c.moveToFirst()) { c.close(); throw new IllegalArgumentException("记录不存在"); }
        return c;
    }
    public void undo(long eventId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor c = eventCursor(db, eventId)) {
            Event e = event(c);
            if (!e.undone) {
                if (e.productId != null) quantity(total(db, c.getLong(8), e.productId) - e.qty, true);
                ContentValues v = new ContentValues(); v.put("undone", 1);
                db.update("events", v, "id=?", args(eventId));
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    public void assign(long eventId, String productId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor c = eventCursor(db, eventId)) {
            Event e = event(c); long task = c.getLong(8);
            if (e.undone || !("pending".equals(e.kind) || "outside".equals(e.kind)))
                throw new IllegalStateException("只能归类未撤销的待核对或单外记录");
            requireProduct(db, task, productId);
            quantity(total(db, task, productId) + e.qty, true);
            ContentValues v = new ContentValues(); v.put("product_id", productId); v.put("kind", "matched");
            db.update("events", v, "id=?", args(eventId));
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    public void markOutside(long eventId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor c = eventCursor(db, eventId)) {
            Event e = event(c);
            if (e.undone || !"pending".equals(e.kind)) throw new IllegalStateException("只能标记未撤销的待核对记录");
            ContentValues v = new ContentValues(); v.put("kind", "outside");
            db.update("events", v, "id=?", args(eventId));
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    public void deleteTask(long taskId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("events", "task_id=?", args(taskId));
            db.delete("products", "task_id=?", args(taskId));
            db.delete("tasks", "id=?", args(taskId));
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    public void finish(long taskId) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues(); v.put("finished", 1);
        if (db.update("tasks", v, "id=?", args(taskId)) != 1) throw new IllegalArgumentException("任务不存在");
    }
    private void requireTask(SQLiteDatabase db, long task) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM tasks WHERE id=?", args(task))) {
            if (!c.moveToFirst()) throw new IllegalArgumentException("任务不存在");
        }
    }
    private void requireProduct(SQLiteDatabase db, long task, String product) {
        required(product, "商品行标识");
        try (Cursor c = db.rawQuery("SELECT 1 FROM products WHERE task_id=? AND id=?", new String[]{Long.toString(task), product})) {
            if (!c.moveToFirst()) throw new IllegalArgumentException("商品不属于本任务");
        }
    }
    private static String[] args(long id) { return new String[]{Long.toString(id)}; }
    private static void required(String value, String label) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(label + "不可为空");
    }
    private static void quantity(long value, boolean zeroAllowed) {
        if (value < (zeroAllowed ? 0 : 1) || value > MAX_QUANTITY)
            throw new IllegalArgumentException("数量必须为" + (zeroAllowed ? "0" : "1") + "至1000000000的整数；撤销后累计也须在此范围内");
    }
}
