package com.daohuo.app;

import java.util.ArrayList;
import java.util.List;

enum ScanMode {
    SMART("智能核对（条码或编号）", "条码或编号"),
    BARCODE("只按条码核对", "条码"),
    SKU("只按编号核对", "商品编号");

    final String label, field;
    ScanMode(String label, String field) { this.label = label; this.field = field; }

    List<Product> matches(List<Product> products, String code) {
        List<Product> found = new ArrayList<>();
        if (code == null || code.isEmpty()) return found;
        for (Product p : products) {
            if ((this != SKU && code.equals(p.barcode)) || (this != BARCODE && code.equals(p.sku))) found.add(p);
        }
        return found;
    }

    String issue(int count) {
        if (this == SMART || count == 1) return "";
        return field + (count == 0 ? "未匹配" : "重复：命中 " + count + " 行，无法唯一识别");
    }
}
