package com.daohuo.app;

import android.test.ActivityInstrumentationTestCase2;
import android.test.RenamingDelegatingContext;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.*;
import java.util.*;

/** Regression: message + list in AlertDialog hid every pending-item action. */
@SuppressWarnings("deprecation")
public class MainActivityTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public MainActivityTest(){super(MainActivity.class);}
    public void testPendingActionsAreVisible() throws Throwable {
        MainActivity activity=getActivity();
        RenamingDelegatingContext context=new RenamingDelegatingContext(activity,"ui-test-");
        context.deleteDatabase("receipt.db");
        ReceiptStore testStore=new ReceiptStore(context);
        Product p=new Product();p.id="1";p.name="测试商品";p.expected=2;
        long task=testStore.importTask("UI测试","ui-test",Collections.singletonList(p));
        testStore.record(task,null,"UNKNOWN",1);
        Field db=MainActivity.class.getDeclaredField("db");db.setAccessible(true);
        ReceiptStore original=(ReceiptStore)db.get(activity);
        try {
            runTestOnUiThread(()->{
                try {
                    db.set(activity,testStore);
                    Method resolve=MainActivity.class.getDeclaredMethod("resolve",ReceiptStore.Event.class);
                    resolve.setAccessible(true);resolve.invoke(activity,testStore.events(task).get(0));
                } catch(Exception e){throw new RuntimeException(e);}
            });
            getInstrumentation().waitForIdleSync();
            AccessibilityNodeInfo root=getInstrumentation().getUiAutomation().getRootInActiveWindow();
            assertNotNull(root);
            assertFalse(root.findAccessibilityNodeInfosByText("在单据里找商品").isEmpty());
            assertFalse(root.findAccessibilityNodeInfosByText("确认是单外商品").isEmpty());
            assertFalse(root.findAccessibilityNodeInfosByText("撤销这次").isEmpty());
        } finally {
            runTestOnUiThread(()->{try{db.set(activity,original);}catch(Exception e){throw new RuntimeException(e);}});
            testStore.close();context.deleteDatabase("receipt.db");
        }
    }
}
