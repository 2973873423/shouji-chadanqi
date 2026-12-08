package com.daohuo.app;

import android.test.AndroidTestCase;
import android.test.RenamingDelegatingContext;
import android.content.Context;
import java.util.Arrays;
import java.util.Collections;

public class ReceiptStoreTest extends AndroidTestCase {
    private ReceiptStore store;
    private Context databaseContext;
    @Override protected void setUp() throws Exception {
        super.setUp();
        databaseContext = new RenamingDelegatingContext(getContext(), "store-test-");
        databaseContext.deleteDatabase("receipt.db");
        store = new ReceiptStore(databaseContext);
    }
    @Override protected void tearDown() throws Exception {
        store.close();
        databaseContext.deleteDatabase("receipt.db");
        super.tearDown();
    }
    private Product product(String id) {
        Product p = new Product();
        p.id = id; p.name = "商品"; p.barcode = "00123"; p.expected = 10;
        return p;
    }
    private long task(String hash) {
        return store.importTask("单据", hash, Arrays.asList(product("a"), product("b")));
    }
    public void testDeleteRemovesOnlySelectedTaskAndAllowsReimport() {
        long first=task("delete"), second=task("keep");
        store.record(first,"a","00123",3);
        store.record(first,null,"unknown",2);
        store.record(second,"a","00123",4);
        store.deleteTask(first);
        store.deleteTask(first);
        assertTrue(store.products(first).isEmpty());
        assertTrue(store.events(first).isEmpty());
        assertEquals(-1L,store.taskByHash("delete"));
        assertEquals(4L,store.received(second,"a"));
        assertEquals(1,store.tasks().size());
        rejects(()->store.record(first,"a","00123",1));
        long fresh=task("delete");
        assertEquals(0L,store.received(fresh,"a"));
    }
    private void rejects(Runnable action) {
        try { action.run(); fail("Expected validation failure"); }
        catch (IllegalArgumentException | IllegalStateException expected) { }
    }
    public void testScopedQuantitiesAndIndependentDuplicateBarcodeRows() {
        long first = task("first"), second = task("second");
        store.record(first, "a", "00123", 3);
        assertEquals(2, store.products(first).size());
        assertEquals(3L, store.received(first, "a"));
        assertEquals(0L, store.received(first, "b"));
        assertEquals(0L, store.received(second, "a"));
    }
    public void testImportResumesAndFailureIsAtomic() {
        long id = task("hash");
        store.record(id, "a", "00123", 2);
        assertEquals(id, task("hash"));
        assertEquals(id, store.taskByHash("hash"));
        assertEquals(1, store.tasks().size());
        assertEquals(2L, store.received(id, "a"));
        rejects(() -> store.importTask("bad", "bad", Arrays.asList(product("a"), product("a"))));
        assertEquals(1, store.tasks().size());
        assertEquals(-1L, store.taskByHash("bad"));
    }
    public void testPendingAssignmentTransfersOnceAndUsesEventTask() {
        long id = task("first");
        Product foreign = product("foreign");
        store.importTask("other", "other", Collections.singletonList(foreign));
        long event = store.record(id, null, "unknown", 4);
        rejects(() -> store.assign(event, "foreign"));
        assertEquals("pending", store.events(id).get(0).kind);
        store.assign(event, "a");
        assertEquals(1, store.events(id).size());
        assertEquals("matched", store.events(id).get(0).kind);
        assertEquals(4L, store.received(id, "a"));
        rejects(() -> store.assign(event, "b"));
        long outside = store.record(id, null, "outside", 1);
        store.markOutside(outside);
        assertEquals("outside", store.events(id).get(0).kind);
        assertEquals(4L, store.received(id, "a"));
    }
    public void testCorrectionZeroAndUndoCannotGoNegative() {
        long id = task("first");
        long original = store.record(id, "a", "00123", 5);
        store.setTotal(id, "a", 0);
        assertEquals(0L, store.received(id, "a"));
        rejects(() -> store.undo(original));
        assertFalse(store.events(id).get(1).undone);
        store.undo(store.events(id).get(0).id);
        assertEquals(5L, store.received(id, "a"));
        store.undo(original);
        store.undo(original);
        assertEquals(0L, store.received(id, "a"));
    }
    public void testManualAssignmentPreservesRegisterIssueWithoutDoubleCounting() {
        long id=task("register issue");
        String issue=ScanMode.BARCODE.issue(2);
        long event=store.record(id,null,"00123",3,issue);
        assertEquals(0L,store.received(id,"a"));
        store.assign(event,"a");
        assertEquals(issue,store.events(id).get(0).scanIssue);
        assertEquals(3L,store.received(id,"a"));
        store.undo(event);
        assertEquals(0L,store.received(id,"a"));
    }
    public void testLimitsAndPersistentStableHistory() {
        long id = task("first");
        rejects(() -> store.record(id, "a", "x", 0));
        rejects(() -> store.record(id, "a", "x", Long.MAX_VALUE));
        rejects(() -> store.setTotal(id, "a", -1));
        store.setTotal(id, "a", 1000000000L);
        rejects(() -> store.record(id, "a", "x", 1));
        long pending = store.record(id, null, "x", 1);
        rejects(() -> store.assign(pending, "a"));
        assertEquals("pending", store.events(id).get(0).kind);
        store.setTotal(id, "a", 0);
        long correction = store.events(id).get(0).id;
        store.record(id, "a", "x", 1);
        rejects(() -> store.undo(correction));
        assertEquals(1L, store.received(id, "a"));
        store.setTotal(id, "a", 1000000000L);
        store.finish(id);
        long next = task("second");
        store.close();
        store = new ReceiptStore(databaseContext);
        assertEquals(next, store.tasks().get(0).id);
        assertEquals(id, store.tasks().get(1).id);
        assertTrue(store.tasks().get(1).finished);
        assertEquals(1000000000L, store.received(id, "a"));
        assertEquals(id, store.taskByHash("first"));
    }
}
