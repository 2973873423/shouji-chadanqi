package com.daohuo.app;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public class ExcelImporterTest {
    @Test public void productNamesAreNotMistakenForMetadata() throws Exception {
        List<Product> p=ExcelImporter.read(book(row(1,"商品名称","数量","条码")+row(2,"备注玩具","2","00123")+row(3,"合计小车","1","00999")));
        assertEquals(2,p.size());
    }
    @Test public void rejectsDtdAndExternalEntity() throws Exception {
        File f=File.createTempFile("unsafe-import", ".xlsx");f.deleteOnExit();
        try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(f))){
            put(z,"xl/workbook.xml","<!DOCTYPE workbook [<!ENTITY external SYSTEM 'file:///not-to-read'>]><workbook>&external;</workbook>");
            put(z,"xl/_rels/workbook.xml.rels","<Relationships/>");
        }
        try{ExcelImporter.read(f);fail("DTD accepted");}catch(IOException expected){assertTrue(expected.getMessage().contains("DTD"));}
    }
    private File book(String rows) throws Exception {
        File f = File.createTempFile("import-test", ".xlsx"); f.deleteOnExit();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            put(z, "xl/workbook.xml", "<workbook xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><sheets><sheet name='测试' sheetId='1' r:id='rId1'/></sheets></workbook>");
            put(z, "xl/_rels/workbook.xml.rels", "<Relationships><Relationship Id='rId1' Target='worksheets/sheet1.xml'/></Relationships>");
            put(z, "xl/worksheets/sheet1.xml", "<worksheet><sheetData>" + rows + "</sheetData></worksheet>");
        } return f;
    }
    private void put(ZipOutputStream z, String path, String xml) throws Exception { z.putNextEntry(new ZipEntry(path)); z.write(xml.getBytes(StandardCharsets.UTF_8)); z.closeEntry(); }
    private String row(int n, String... values) { StringBuilder s = new StringBuilder("<row r='" + n + "'>"); for(int i=0;i<values.length;i++) s.append("<c r='").append((char)('A'+i)).append(n).append("' t='inlineStr'><is><t>").append(values[i]).append("</t></is></c>"); return s.append("</row>").toString(); }
    @Test public void repeatedHeadersAndSharedBarcodesKeepIdentity() throws Exception {
        List<Product> p=ExcelImporter.read(book(row(1,"商品名称","数量","条码","单价")+row(2,"玩具","2","00123","10")+row(3,"数量","条码","商品名称","零售价")+row(4,"3","00123","玩具","20")));
        assertEquals(2,p.size()); assertEquals("00123",p.get(0).barcode); assertEquals(3,p.get(1).expected); assertEquals("零售价",p.get(1).priceLabel); assertNotEquals(p.get(0).id,p.get(1).id);
    }
    @Test public void invalidRowsFailWholeImport() throws Exception {
        for(String qty: new String[]{"", "-1", "1.5", "1000000001", "oops"}) {
            try { ExcelImporter.read(book(row(1,"商品名称","数量")+row(2,"玩具",qty))); fail(qty); } catch(IOException expected) { assertTrue(expected.getMessage().contains("2")); }
        }
        try {ExcelImporter.read(book(row(1,"商品名称","数量","条码")+row(2,"","1","123"))); fail();} catch(IOException expected) { }
    }
    @Test public void actualSamples() throws Exception {
        String single=System.getenv("DAOHUO_TEST_XLS"), combined=System.getenv("DAOHUO_TEST_XLSX");
        org.junit.Assume.assumeTrue(single!=null && combined!=null);
        File xls=new File(single);
        File xlsx=new File(combined);
        org.junit.Assume.assumeTrue(xls.exists() && xlsx.exists());
        List<Product> a=ExcelImporter.read(xls), b=ExcelImporter.read(xlsx);
        assertEquals(25,a.size()); assertEquals(1256,b.size()); assertEquals(9,b.stream().map(p->p.document).distinct().count()); assertEquals("零售价",a.get(0).priceLabel); assertEquals("6953706407526",a.get(0).barcode);
        assertEquals(2,ScanMode.BARCODE.matches(b,"6975609591713").size());
        assertTrue(ScanMode.SKU.matches(b,"6975609591713").isEmpty());
        assertEquals(2,ScanMode.SKU.matches(b,"DDM-958-23").size());
    }
    @Test public void strictScansUseOnlyTheSelectedExcelColumn() throws Exception {
        List<Product> items=ExcelImporter.read(book(row(1,"商品名称","数量","对方商品编号","条码","单价")
            +row(2,"甲","1","A","00123","27")+row(3,"乙","1","B","00123","270")
            +row(4,"丙","1","00123","C","3")+row(5,"丁","1","D","D","4")));
        assertEquals(3,ScanMode.SMART.matches(items,"00123").size());
        assertEquals(2,ScanMode.BARCODE.matches(items,"00123").size());
        assertEquals("丙",ScanMode.SKU.matches(items,"00123").get(0).name);
        assertTrue(ScanMode.SKU.matches(items,"C").isEmpty());
        assertTrue(ScanMode.BARCODE.matches(items,"A").isEmpty());
        assertTrue(ScanMode.BARCODE.matches(items,"123").isEmpty());
        assertTrue(ScanMode.SKU.matches(items,"甲").isEmpty());
        assertTrue(ScanMode.SMART.matches(items,"").isEmpty());
        assertEquals(1,ScanMode.SMART.matches(items,"D").size());
        assertFalse(ScanMode.BARCODE.issue(2).isEmpty());
        assertFalse(ScanMode.SKU.issue(0).isEmpty());
        assertEquals("",ScanMode.SKU.issue(1));
    }
}
