package com.daohuo.app;

import java.io.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.ext.DefaultHandler2;
import jxl.*;

/** Bounded, offline import. Formula values must already be cached by the spreadsheet app. */
public final class ExcelImporter {
    private static final long MAX_XML=64L*1024*1024;
    private static final int MAX_TEXT=8192;
    private ExcelImporter() { }
    public static List<Product> read(File file) throws Exception {
        if(file.length()>20L*1024*1024) throw new IOException("文件超过20MB");
        byte[] magic=new byte[8];
        try(InputStream in=new FileInputStream(file)) { if(in.read(magic)!=8) throw new IOException("文件不完整"); }
        List<Product> result=new ArrayList<>();
        if(magic[0]=='P' && magic[1]=='K') readXlsx(file,result);
        else if(Arrays.equals(magic,new byte[]{(byte)0xd0,(byte)0xcf,0x11,(byte)0xe0,(byte)0xa1,(byte)0xb1,0x1a,(byte)0xe1})) readXls(file,result);
        else throw new IOException("请选择有效的xls或xlsx文件");
        if(result.isEmpty()) throw new IOException("未找到含商品名称和数量的明细表头");
        return result;
    }
    private static void readXls(File file,List<Product> result) throws Exception {
        WorkbookSettings settings=new WorkbookSettings(); settings.setSuppressWarnings(true);
        Workbook book=Workbook.getWorkbook(file,settings);
        try {
            for(int s=0;s<book.getNumberOfSheets();s++) {
                Sheet sheet=book.getSheet(s); Rows rows=new Rows(sheet.getName(),s,result);
                if(sheet.getRows()>100000 || sheet.getColumns()>16384) throw new IOException("表格尺寸超限");
                for(int r=0;r<sheet.getRows();r++) {
                    Map<Integer,String> cells=new HashMap<>();
                    for(Cell c:sheet.getRow(r)) {
                        String value=c.getContents();
                        if(c instanceof NumberCell) value=number(Double.toString(((NumberCell)c).getValue()),c.getCellFormat()==null?"":c.getCellFormat().getFormat().getFormatString());
                        checked(value); if(!value.isEmpty()) cells.put(c.getColumn(),value);
                    }
                    rows.accept(r+1,cells);
                }
            }
        } finally {book.close();}
    }
    private static String checked(String value) throws IOException { if(value.length()>MAX_TEXT) throw new IOException("单元格超过8192字符"); return value; }
    private static String number(String raw,String format) throws IOException {
        try {
            BigDecimal n=new BigDecimal(raw); if(n.precision()>100 || Math.abs((long)n.scale())>100) throw new IOException("数字超限");
            String value=n.stripTrailingZeros().toPlainString();
            // ponytail: preserve simple zero masks; complex Excel number formats need a full format engine.
            if(format.matches("0{2,100}") && n.signum()>=0 && n.stripTrailingZeros().scale()<=0) while(value.length()<format.length()) value="0"+value;
            return value;
        } catch(NumberFormatException e) {throw new IOException("无效数字: "+raw,e);}
    }
    private static final class Rows {
        final String sheet; final int sheetIndex; final List<Product> out;
        String document="", priceLabel=""; Map<String,Integer> columns=new HashMap<>();
        Rows(String s,int i,List<Product> o){sheet=s;sheetIndex=i;out=o;}
        String get(Map<Integer,String> cells,String key){return cells.getOrDefault(columns.getOrDefault(key,-1),"").trim();}
        void accept(int row,Map<Integer,String> cells) throws IOException {
            Map<String,Integer> header=new HashMap<>();
            for(Map.Entry<Integer,String> c:cells.entrySet()) { String key=key(c.getValue()); if(key!=null) header.put(key,c.getKey()); }
            if(header.containsKey("name") && header.containsKey("qty")) {columns=header;priceLabel=get(cells,"price");return;}
            for(Map.Entry<Integer,String> c:cells.entrySet()) {
                String label=c.getValue().trim().replace("：","").replace(":","");
                if(label.equals("单据编号") || label.equals("单号")) {document=cells.getOrDefault(c.getKey()+1,"").trim(); columns.clear(); return;}
            }
            if(columns.isEmpty() || cells.isEmpty()) return;
            String first=cells.entrySet().stream().min(Map.Entry.comparingByKey()).get().getValue().trim();
            if(first.matches("(合计|总计|小计|录单日期|经手人|部门|发货仓库|收款日期|摘要|附加说明|购买单位|制单人|备注)[：:]?")) return;
            if(first.matches("折扣销售[（(]?[0-9]*[）)]?")) {columns.clear();return;}
            String name=get(cells,"name"),sku=get(cells,"sku"),barcode=get(cells,"barcode"),qty=get(cells,"qty");
            // ponytail: numbered reports use unlabelled quantity/amount footers; other layouts require an explicit total label.
            if(name.isEmpty() && sku.isEmpty() && barcode.isEmpty() && get(cells,"line").isEmpty()) {
                if(columns.containsKey("line") && !qty.isEmpty() && cells.keySet().stream().allMatch(c -> c.equals(columns.get("qty")) || c.equals(columns.get("price")))) return;
                if(qty.isEmpty()) return;
            }
            if(name.isEmpty()) throw error(row,"缺少商品名称");
            long quantity;
            try {quantity=new BigDecimal(qty).longValueExact(); if(quantity<0 || quantity>1000000000L) throw new ArithmeticException();}
            catch(NumberFormatException|ArithmeticException e) {throw error(row,"数量必须是0至1000000000的整数（原值："+qty+"）");}
            Product p=new Product(); p.id=sheetIndex+":"+row;p.sheet=sheet;p.sourceRow=row;p.document=document.isEmpty()?sheet:document;p.name=name;p.sku=sku;p.barcode=barcode;p.expected=quantity;p.price=get(cells,"price");p.priceLabel=priceLabel;p.unit=get(cells,"unit");
            if(out.size()>=50000) throw error(row,"明细超过50000行"); out.add(p);
        }
        IOException error(int row,String message){return new IOException(sheet+" 第"+row+"行："+message);}
    }
    private static String key(String value) {
        switch(value.trim().replace(" ","")) {
            case "商品全名":case "商品名称":case "品名":case "名称":return "name";
            case "数量":case "应收数量":case "发货数量":return "qty";
            case "对方商品编号":case "商品编号":case "货号":case "编码":case "SKU":return "sku";
            case "条码":case "商品条码":case "条形码":return "barcode";
            case "单价":case "零售价":case "进价":case "批发价":return "price";
            case "单位":return "unit";
            case "行号":case "序号":return "line";
            default:return null;
        }
    }
    private static void readXlsx(File file,List<Product> result) throws Exception {
        try(ZipFile zip=new ZipFile(file)) {
            long total=0; Set<String> names=new HashSet<>();
            for(Enumeration<? extends ZipEntry> e=zip.entries();e.hasMoreElements();) {ZipEntry z=e.nextElement(); if(!names.add(z.getName())) throw new IOException("ZIP重复条目"); if(z.getSize()<0 || z.getSize()>MAX_XML-total) throw new IOException("解压内容超过64MB");total+=z.getSize();}
            long[] budget={MAX_XML}; List<String> strings=new ArrayList<>(); Map<String,String> formats=new HashMap<>(); List<String> styles=new ArrayList<>();
            if(zip.getEntry("xl/sharedStrings.xml")!=null) parse(zip,"xl/sharedStrings.xml",budget,new DefaultHandler2(){StringBuilder text; boolean capture;
                public void startElement(String u,String l,String q,Attributes a){if(l.equals("si"))text=new StringBuilder();if(l.equals("t"))capture=true;}
                public void characters(char[] c,int s,int n)throws SAXException{if(capture){text.append(c,s,n);if(text.length()>MAX_TEXT)throw new SAXException("单元格超过8192字符");}}
                public void endElement(String u,String l,String q){if(l.equals("t"))capture=false;if(l.equals("si")){strings.add(text.toString());text=null;}}
            });
            if(zip.getEntry("xl/styles.xml")!=null) parse(zip,"xl/styles.xml",budget,new DefaultHandler2(){boolean cell;
                public void startElement(String u,String l,String q,Attributes a){if(l.equals("numFmt"))formats.put(a.getValue("numFmtId"),a.getValue("formatCode"));if(l.equals("cellXfs"))cell=true;if(l.equals("xf")&&cell)styles.add(formats.getOrDefault(a.getValue("numFmtId"),""));}
                public void endElement(String u,String l,String q){if(l.equals("cellXfs"))cell=false;}
            });
            Map<String,String> links=new HashMap<>();
            parse(zip,"xl/_rels/workbook.xml.rels",budget,new DefaultHandler2(){public void startElement(String u,String l,String q,Attributes a)throws SAXException {if(l.equals("Relationship") && !"External".equals(a.getValue("TargetMode"))) {String target=a.getValue("Target"); if(target==null || target.contains("..") || target.contains("\\")) throw new SAXException("无效工作表路径"); links.put(a.getValue("Id"),target.startsWith("/")?target.substring(1):"xl/"+target);}}});
            List<String[]> sheets=new ArrayList<>();
            parse(zip,"xl/workbook.xml",budget,new DefaultHandler2(){public void startElement(String u,String l,String q,Attributes a){if(l.equals("sheet")) {String id=a.getValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships","id");if(id==null)id=a.getValue("r:id");sheets.add(new String[]{a.getValue("name"),links.get(id)});}}});
            for(int i=0;i<sheets.size();i++) {String[] sheet=sheets.get(i); Rows rows=new Rows(sheet[0],i,result);parse(zip,sheet[1],budget,new SheetHandler(rows,strings,styles));}
        }
    }
    private static final class SheetHandler extends DefaultHandler2 {
        final Rows rows;final List<String> strings,styles;Map<Integer,String> cells=new HashMap<>();
        int row=0,col=-1,style=-1; String type;StringBuilder text=new StringBuilder();boolean capture;
        SheetHandler(Rows r,List<String>s,List<String>f){rows=r;strings=s;styles=f;}
        public void startElement(String u,String l,String q,Attributes a)throws SAXException {
            try {
                if(l.equals("row")){int next=a.getValue("r")==null?row+1:Integer.parseInt(a.getValue("r"));if(next<=row || next>1048576)throw new IOException("无效行号");row=next;col=-1;cells.clear();}
                if(l.equals("c")){String ref=a.getValue("r");int next=col+1;if(ref!=null){next=0;int j=0;while(j<ref.length()&&ref.charAt(j)>='A'&&ref.charAt(j)<='Z'){next=next*26+ref.charAt(j++)-'A'+1;if(next>16384)throw new IOException("列数超限");}next--;if(j==0 || !ref.substring(j).equals(Integer.toString(row)))throw new IOException("无效单元格地址");} if(next<=col || next>16383)throw new IOException("无效列号");col=next;type=a.getValue("t");style=a.getValue("s")==null?-1:Integer.parseInt(a.getValue("s"));text.setLength(0);}
                if(l.equals("v")||l.equals("t"))capture=true;
            }catch(Exception e){throw new SAXException(e);}
        }
        public void characters(char[] c,int s,int n)throws SAXException{if(capture){text.append(c,s,n);if(text.length()>MAX_TEXT)throw new SAXException("单元格超过8192字符");}}
        public void endElement(String u,String l,String q)throws SAXException {
            try {
                if(l.equals("v")||l.equals("t"))capture=false;
                if(l.equals("c")){String value=text.toString();if("s".equals(type))value=strings.get(Integer.parseInt(value));else if(!value.isEmpty()&&(type==null||type.equals("n")))value=number(value,style>=0?styles.get(style):"");if(!value.isEmpty())cells.put(col,value);}
                if(l.equals("row"))rows.accept(row,cells);
            }catch(Exception e){throw new SAXException(e);}
        }
    }
    private static void parse(ZipFile zip,String path,long[] budget,DefaultHandler2 handler)throws Exception {
        ZipEntry entry=path==null?null:zip.getEntry(path);if(entry==null)throw new IOException("缺少工作簿组件："+path);
        SAXParserFactory factory=SAXParserFactory.newInstance();factory.setNamespaceAware(true);
        XMLReader reader=factory.newSAXParser().getXMLReader();
        reader.setFeature("http://xml.org/sax/features/external-general-entities",false);reader.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        reader.setProperty("http://xml.org/sax/properties/lexical-handler",new DefaultHandler2(){public void startDTD(String name,String publicId,String systemId)throws SAXException{throw new SAXException("不允许XML DTD");}});
        reader.setEntityResolver((publicId,systemId)->{throw new SAXException("不允许外部实体");});reader.setContentHandler(handler);reader.setErrorHandler(handler);
        try(InputStream in=new FilterInputStream(zip.getInputStream(entry)){
            public int read()throws IOException{int b=super.read();if(b>=0 && --budget[0]<0)throw new IOException("解压内容超过64MB");return b;}
            public int read(byte[] b,int off,int len)throws IOException{int n=in.read(b,off,len);if(n>0 && (budget[0]-=n)<0)throw new IOException("解压内容超过64MB");return n;}
        }) {reader.parse(new InputSource(in));}
        catch(SAXException e){throw new IOException(e.getMessage(),e);}
    }
}
