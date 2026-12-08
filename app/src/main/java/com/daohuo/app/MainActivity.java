package com.daohuo.app;

import android.app.*;
import android.os.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Native, offline receiving workflow. Every confirmed write goes through ReceiptStore. */
public class MainActivity extends Activity {
    private static final int PICK=10, SCAN=11, EXPORT=12;
    private static final long MAX_FILE=20L*1024*1024, MAX_QTY=1_000_000_000L;
    private static final int GREEN=0xff17634c, INK=0xff173c30, PAPER=0xfff6f5ef, MUTED=0xff62716b;
    private ReceiptStore db;
    private long taskId=-1, receiptId=-1;
    private String screen="home", code="", selectedId="", input="1", resultFilter="少货", query="";
    private boolean entering=false, importing=false;
    private List<Product> products=new ArrayList<>();
    private LinearLayout body;
    private EditText quantity;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private String pendingUri;
    private File stagedFile;
    private String stagedName="", stagedHash="";
    private Set<String> stagedScope;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        db=new ReceiptStore(this);
        if(saved!=null){taskId=saved.getLong("task",-1);receiptId=saved.getLong("receipt",-1);screen=saved.getString("screen","home");code=saved.getString("code","");selectedId=saved.getString("selected","");input=saved.getString("qty","1");entering=saved.getBoolean("entering");pendingUri=saved.getString("uri");String stage=saved.getString("staged");if(stage!=null){File candidate=new File(getCacheDir(),stage);if(stage.startsWith("import-")&&!stage.contains("/")&&!stage.contains("\\")&&candidate.isFile())stagedFile=candidate;}stagedName=saved.getString("stagedName","");stagedHash=saved.getString("stagedHash","");ArrayList<String> scope=saved.getStringArrayList("scope");if(scope!=null)stagedScope=new HashSet<>(scope);}
        try{if(taskId>=0)products=db.products(taskId);render();if(stagedFile!=null)restorePreview();else if(pendingUri!=null)receive(Uri.parse(pendingUri));else if(saved==null)accept(getIntent());}catch(Exception e){error(e);home();}
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);accept(intent);}
    @Override public void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);rememberInput();out.putLong("task",taskId);out.putLong("receipt",receiptId);out.putString("screen",screen);out.putString("code",code);out.putString("selected",selectedId);out.putString("qty",input);out.putBoolean("entering",entering);out.putString("uri",pendingUri);if(stagedFile!=null)out.putString("staged",stagedFile.getName());out.putString("stagedName",stagedName);out.putString("stagedHash",stagedHash);if(stagedScope!=null)out.putStringArrayList("scope",new ArrayList<>(stagedScope));}
    @Override protected void onDestroy(){worker.shutdownNow();db.close();super.onDestroy();}
    @Override public void onBackPressed(){if(importing){Toast.makeText(this,"正在保存，请稍候",Toast.LENGTH_SHORT).show();return;}if(screen.equals("preview")){cancelPreview();return;}if(entering){confirm("这笔还没有记下","放弃当前输入并返回？",()->{entering=false;selectedId="";scanPage();});}else if(!screen.equals("home")){home();}else super.onBackPressed();}
    private void rememberInput(){if(quantity!=null)input=quantity.getText().toString();}
    private void accept(Intent i){if(i==null)return;Uri uri=null;try{if(Intent.ACTION_VIEW.equals(i.getAction()))uri=i.getData();else if(Intent.ACTION_SEND.equals(i.getAction()))uri=i.getParcelableExtra(Intent.EXTRA_STREAM);if(uri==null&&i.getClipData()!=null&&i.getClipData().getItemCount()>0)uri=i.getClipData().getItemAt(0).getUri();}catch(Exception e){error(e);return;}if(uri!=null){Uri file=uri;if(entering)confirm("收到新文件","当前这笔还没记下，放弃输入并打开新文件？",()->{entering=false;receive(file);});else receive(file);}}
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private void page(String title,String subtitle){quantity=null;LinearLayout root=column();root.setBackgroundColor(PAPER);root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);body=column();body.setPadding(dp(20),dp(22),dp(20),dp(26));scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,-1));setContentView(root);text(body,"到货 / 验货助手",13,GREEN,true);gap(body,16);text(body,title,26,INK,true);if(!subtitle.isEmpty())text(body,subtitle,13,MUTED,false);gap(body,16);}
    private TextView text(LinearLayout parent,String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setLineSpacing(dp(4),1);if(bold)t.setTypeface(null,Typeface.BOLD);parent.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;}
    private void gap(LinearLayout parent,int size){Space s=new Space(this);parent.addView(s,new LinearLayout.LayoutParams(1,dp(size)));}
    private Button button(LinearLayout parent,String label,boolean primary,Runnable action){Button b=new Button(this);b.setText(label);b.setTextSize(16);b.setAllCaps(false);b.setMinHeight(dp(50));b.setPadding(dp(12),dp(10),dp(12),dp(10));b.setBackground(bg(primary?GREEN:0xffe6eee4,12));b.setTextColor(primary?Color.WHITE:GREEN);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);parent.addView(b,lp);b.setOnClickListener(v->{try{action.run();}catch(Exception e){error(e);}});return b;}
    private LinearLayout card(){LinearLayout c=column();c.setPadding(dp(16),dp(16),dp(16),dp(16));c.setBackground(bg(Color.WHITE,14));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(14);body.addView(c,lp);return c;}
    private void notice(String s){LinearLayout c=card();c.setBackground(bg(0xffe7eee2,12));text(c,s,14,INK,false);}
    private void error(Exception e){if(!isFinishing()&&!isDestroyed())new AlertDialog.Builder(this).setTitle("这次操作没有完成").setMessage(e.getMessage()==null?"请重试，已保存记录不会改变。":e.getMessage()).setPositiveButton("知道了",null).show();}
    private void confirm(String title,String message,Runnable action){new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("返回",null).setPositiveButton("确认",(d,w)->{try{action.run();}catch(Exception e){error(e);}}).show();}
    private void render(){if(taskId<0||screen.equals("home"))home();else if(screen.equals("results"))results();else scanPage();}
    private void home(){screen="home";page("开始验货","离线使用 · 单据和进度保存在这台手机");button(body,"选择 Excel 文件",true,()->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");startActivityForResult(i,PICK);});button(body,"怎么导入微信里的文件？",false,()->new AlertDialog.Builder(this).setTitle("从微信打开单据").setMessage("1. 在微信里下载并打开 Excel 文件。\n2. 点右上角菜单，选择“其他应用打开”或外部分享。\n3. 选择“到货验货”。\n\n如果没有这个入口，先保存文件，再回到这里点“选择 Excel 文件”。具体菜单随微信版本不同。\n支持 .xls 和 .xlsx。").setPositiveButton("知道了",null).show());gap(body,20);List<ReceiptStore.Task> tasks=db.tasks();if(tasks.isEmpty())notice("打开一张单据，扫码后填写这次到货数量。确认后才会计数。");else{text(body,"继续已有验货",18,INK,true);for(ReceiptStore.Task t:tasks){button(body,t.name+(t.finished?" · 本轮已结束":" · 进行中"),false,()->{taskId=t.id;products=db.products(taskId);entering=false;receiptId=-1;scanPage();});button(body,"删除这张单据",false,()->confirm("删除单据？",t.name+"\n该任务的验货记录将永久删除，需要保留结果请先导出。",()->{db.deleteTask(t.id);getPreferences(MODE_PRIVATE).edit().remove("mode."+t.id).apply();if(taskId==t.id){taskId=-1;entering=false;receiptId=-1;selectedId="";products.clear();}home();}));}}button(body,"关于与开源许可",false,this::about);}
    private String filename(Uri uri){String name="微信单据";try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())name=c.getString(0);}catch(Exception ignored){}return name==null?"到货单据":name;}
    private void receive(Uri uri){if(importing){notice("正在读取一份文件，请完成后再打开下一份。");return;}String scheme=uri.getScheme();if(!"content".equals(scheme)&&!"file".equals(scheme)){error(new IOException("请选择微信分享或手机中的 Excel 文件。"));return;}stagedScope=null;stagedFile=null;importing=true;pendingUri=uri.toString();page("正在读取单据","文件保存在手机本地，正在识别商品…");String name=filename(uri);worker.execute(()->{File temporary=new File(getCacheDir(),"import-"+UUID.randomUUID());try{MessageDigest digest=MessageDigest.getInstance("SHA-256");try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temporary)){if(in==null)throw new IOException("文件未下载或授权已失效，请在微信里重新打开。");byte[] bytes=new byte[8192];long size=0;int n;while((n=in.read(bytes))!=-1){if(Thread.currentThread().isInterrupted())throw new IOException("读取已中断，请重新打开文件。");size+=n;if(size>MAX_FILE)throw new IOException("文件超过20MB，请拆分后导入。");digest.update(bytes,0,n);out.write(bytes,0,n);}}List<Product> loaded=ExcelImporter.read(temporary);if(loaded.isEmpty())throw new IOException("未找到商品明细，请检查表格中是否有商品名称、数量和条码/商品编号。");StringBuilder h=new StringBuilder();for(byte b:digest.digest())h.append(String.format(Locale.ROOT,"%02x",b));String hash=h.toString();runOnUiThread(()->{if(isDestroyed())return;importing=false;pendingUri=null;preview(name,hash,temporary,loaded);});}catch(Exception e){temporary.delete();runOnUiThread(()->{if(isDestroyed())return;importing=false;pendingUri=null;home();error(new IOException("读取失败："+(e.getMessage()==null?"请在微信下载后重新打开。":e.getMessage())));});}});}
    private String section(Product p){return p.sheet+" / "+p.document;}
    private void restorePreview(){
        importing=true;page("恢复导入预览","正在读取已保存的单据副本…");
        File file=stagedFile;
        worker.execute(()->{try{List<Product> loaded=ExcelImporter.read(file);runOnUiThread(()->{if(isDestroyed())return;importing=false;preview(stagedName,stagedHash,file,loaded);});}
        catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;importing=false;cancelPreview();error(e);});}});
    }
    private void cancelPreview(){
        if(stagedFile!=null)stagedFile.delete();
        stagedFile=null;stagedScope=null;pendingUri=null;home();
    }
    private void preview(String name,String hash,File file,List<Product> loaded){
        screen="preview";stagedFile=file;stagedName=name;stagedHash=hash;pendingUri=null;
        page("确认这次验哪些货",name);
        LinkedHashMap<String,Integer> sections=new LinkedHashMap<>();
        for(Product p:loaded)sections.merge(section(p),1,Integer::sum);
        if(stagedScope==null)stagedScope=new HashSet<>(sections.keySet());
        text(body,"共 "+loaded.size()+" 条商品 · "+sections.size()+" 张单据",20,INK,true);
        long missing=loaded.stream().filter(p->p.barcode.isEmpty()).count();
        notice("原表数量与价格会完整保留。"+(missing>0?"其中 "+missing+" 条没有条码，可按名称或编号查找。":"")+"\n数量按原表单位登记，不自动换算箱/盒/个。");
        for(Map.Entry<String,Integer> e:sections.entrySet()){
            CheckBox c=new CheckBox(this);c.setText(e.getKey()+"（"+e.getValue()+"条）");
            c.setChecked(stagedScope.contains(e.getKey()));c.setMinHeight(dp(48));
            c.setOnCheckedChangeListener((view,on)->{if(on)stagedScope.add(e.getKey());else stagedScope.remove(e.getKey());});
            body.addView(c);
        }
        button(body,"开始验货",true,()->{
            if(importing)return;
            if(stagedScope.isEmpty())throw new IllegalArgumentException("至少选择一张单据。");
            List<Product> subset=new ArrayList<>();
            for(Product item:loaded)if(stagedScope.contains(section(item)))subset.add(item);
            List<String> scope=new ArrayList<>(stagedScope);Collections.sort(scope);
            String taskHash=hash+"|"+scope.toString();
            String scopeName=scope.size()==sections.size()?"全部"+scope.size()+"张单据":String.join("、",scope);
            String displayName=name+" · "+scopeName;
            importing=true;page("正在保存验货单","请稍候，正在保存 "+subset.size()+" 条商品…");
            worker.execute(()->{
                // A task-local helper keeps Activity destruction from closing the transaction.
                try(ReceiptStore store=new ReceiptStore(getApplicationContext())){
                    File imports=new File(getFilesDir(),"imports");
                    if(!imports.exists()&&!imports.mkdirs())throw new IOException("无法保存单据副本。");
                    File copy=new File(imports,hash);
                    if(!copy.exists()){
                        File partial=new File(imports,hash+".part-"+UUID.randomUUID());
                        try(InputStream in=new FileInputStream(file);FileOutputStream out=new FileOutputStream(partial)){
                            byte[] buf=new byte[8192];int n;
                            while((n=in.read(buf))!=-1){if(Thread.currentThread().isInterrupted())throw new IOException("保存中断，请重新打开文件。");out.write(buf,0,n);}
                            out.getFD().sync();
                        }catch(Exception e){partial.delete();throw e;}
                        try{java.nio.file.Files.move(partial.toPath(),copy.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE);}
                        catch(Exception e){partial.delete();throw e;}
                    }
                    long prior=store.taskByHash(taskHash), id=store.importTask(displayName,taskHash,subset);
                    runOnUiThread(()->{
                        if(isDestroyed())return;
                        importing=false;taskId=id;products=db.products(id);
                        entering=false;receiptId=-1;file.delete();stagedFile=null;stagedScope=null;pendingUri=null;
                        scanPage();if(prior>=0)Toast.makeText(this,"已打开此前的验货记录",Toast.LENGTH_LONG).show();
                    });
                }catch(Exception e){runOnUiThread(()->{if(isDestroyed())return;importing=false;preview(name,hash,file,loaded);error(e);});}
            });
        });
        button(body,"暂不导入",false,this::cancelPreview);
    }
    private Product product(String id){for(Product p:products)if(p.id.equals(id))return p;return null;}
    private String taskName(){for(ReceiptStore.Task t:db.tasks())if(t.id==taskId)return t.name;return "到货单据";}
    private String price(Product p){return p.price.isEmpty()?"原表未提供价格":p.priceLabel+" ¥"+p.price;}
    private String unit(Product p){return p.unit.isEmpty()?"按单据口径（原表未标单位）":p.unit;}
    private ScanMode scanMode() {
        String saved=getPreferences(MODE_PRIVATE).getString("mode."+taskId,ScanMode.SMART.name());
        return ScanMode.valueOf(saved);
    }
    private void selectMode() {
        ScanMode[] modes=ScanMode.values();
        String[] labels=new String[modes.length];
        for(int i=0;i<modes.length;i++) labels[i]=modes[i].label;
        new AlertDialog.Builder(this).setTitle("本单的收银识别方式")
            .setSingleChoiceItems(labels,scanMode().ordinal(),(dialog,index)->{
                getPreferences(MODE_PRIVATE).edit().putString("mode."+taskId,modes[index].name()).apply();
                dialog.dismiss();scanPage();
            }).setNegativeButton("返回",null).show();
    }
    private void unmatchedCard(LinearLayout card, ScanMode mode) {
        text(card,code,20,INK,true);
        if(mode==ScanMode.SMART) {
            text(card,"可以先记录数量，稍后核对商品。",14,MUTED,false);
            button(card,"按名称 / 编号找到商品",false,()->choose(products,id->{selectedId=id;rememberInput();scanPage();}));
            return;
        }
        List<Product> candidates=mode.matches(products,code);
        text(card,mode.issue(candidates.size()),17,0xff994916,true);
        if(!candidates.isEmpty()) {
            String[] labels=new String[candidates.size()];
            for(int i=0;i<labels.length;i++){
                Product p=candidates.get(i);
                labels[i]=p.name+" · "+price(p)+"\n编号 "+p.sku+" · 条码 "+p.barcode+"\n"+p.document+" · 第"+p.sourceRow+"行";
            }
            button(card,"查看冲突商品及价格",false,()->new AlertDialog.Builder(this).setTitle("同一"+mode.field+"对应的明细")
                .setItems(labels,null).setNegativeButton("返回",null).show());
        }
        text(card,"记下后列入收银识别异常，数量暂存待核对。",14,MUTED,false);
    }
    private void scanPage(){screen="scan";ScanMode mode=scanMode();page("扫码验货",taskName());if(entering)text(body,mode.label,14,GREEN,true);if(entering){Product p=product(selectedId);LinearLayout c=card();text(c,p==null?"需要核对 · 尚未计入商品":"单内商品 · 尚未记下",13,GREEN,true);if(p!=null){text(c,p.name,20,INK,true);text(c,price(p),14,MUTED,false);summary(c,p);button(c,"查看详情",false,()->details(p));}else{unmatchedCard(c,mode);}gap(body,18);text(body,"这次到了多少？",18,INK,true);text(body,p==null?"按单据口径输入":unit(p),13,MUTED,false);quantity=new EditText(this);quantity.setTextSize(28);quantity.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);quantity.setSingleLine(true);quantity.setText(input);quantity.setSelectAllOnFocus(true);quantity.setContentDescription("本次到货数量");body.addView(quantity,new LinearLayout.LayoutParams(-1,dp(64)));button(body,p==null?"先记下，稍后核对":"记下，继续扫",true,()->save(false));button(body,"取消这次，不计数",false,()->{entering=false;selectedId="";input="1";scanPage();});}else{button(body,mode==ScanMode.SKU?"扫描商品编号":"扫描商品条码",true,()->startActivityForResult(new Intent(this,ScannerActivity.class),SCAN));button(body,mode==ScanMode.SMART?"输入条码 / 搜名称或编号":"输入"+mode.field,false,this::search);button(body,"核对方式 · "+mode.label,false,this::selectMode);ReceiptStore.Event last=null;for(ReceiptStore.Event e:db.events(taskId))if(e.id==receiptId)last=e;if(last!=null){ReceiptStore.Event e=last;Product p=product(e.productId);LinearLayout c=card();c.setBackground(bg(0xffe5eee0,14));text(c,e.undone?"本次已撤销":"✓ 已记下",13,GREEN,true);text(c,p==null?e.code:p.name,20,INK,true);text(c,"本次数量 "+e.qty,20,INK,true);if(!e.scanIssue.isEmpty())text(c,e.scanIssue,15,0xff994916,true);if(p!=null){summary(c,p);text(c,price(p),14,MUTED,false);button(c,"查看详情",false,()->details(p));}else button(c,"核对这笔商品",false,()->resolve(e));if(!e.undone)button(c,"撤销本次",false,()->{db.undo(e.id);scanPage();});}else notice(mode==ScanMode.SMART?"对准商品条码。点击“记下”才会计数。":"只在单据的"+mode.field+"列查找。未命中或命中多行时会提示异常。");}gap(body,16);button(body,"查看验货清单",false,()->leaveEntry(false));button(body,"最近登记 / 撤销",false,this::history);button(body,"结束本轮，查看差异",false,()->leaveEntry(true));button(body,"返回单据列表",false,()->{if(entering)confirm("这笔还没记下","放弃这笔输入并返回？",()->{entering=false;home();});else home();});}
    private void summary(LinearLayout c,Product p){long n=db.received(taskId,p.id);text(c,"应到 "+p.expected+"    已到 "+n,18,INK,true);text(c,n==p.expected?"数量已齐":n>p.expected?"多到 "+(n-p.expected):"还差 "+(p.expected-n),16,n>p.expected?0xffa14a16:GREEN,true);}
    private void save(boolean confirmed){if(!entering)return;rememberInput();long qty=parseQuantity(input,false);Product p=product(selectedId);if(p!=null&&db.received(taskId,p.id)+qty>p.expected&&!confirmed){confirm("这次记下后会多到 "+(db.received(taskId,p.id)+qty-p.expected),"请核对实物数量，确认后保留多到记录。",()->save(true));return;}ScanMode mode=scanMode();String issue=p==null && mode!=ScanMode.SMART?mode.issue(mode.matches(products,code).size()):"";long id=db.record(taskId,p==null?null:p.id,code,qty,issue);receiptId=id;entering=false;selectedId="";input="1";hideKeyboard();scanPage();}
    private long parseQuantity(String value,boolean zero){if(value==null||!value.matches("[0-9]{1,10}"))throw new IllegalArgumentException("请输入"+(zero?"0或":"大于0的")+"整数数量。");long n=Long.parseLong(value);if(n<(zero?0:1)||n>MAX_QTY)throw new IllegalArgumentException("数量范围为"+(zero?0:1)+"到"+MAX_QTY+"，请核对。");return n;}
    private void hideKeyboard(){((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(body.getWindowToken(),0);}
    private void barcode(String value){code=value.trim();input="1";selectedId="";entering=true;ScanMode mode=scanMode();List<Product> matches=mode.matches(products,code);if(matches.size()==1)selectedId=matches.get(0).id;scanPage();if(mode==ScanMode.SMART && matches.size()>1)choose(matches,id->{selectedId=id;scanPage();});}
    private interface Selection{void select(String id);}
    private void choose(List<Product> choices,Selection select){LinearLayout layout=column();layout.setPadding(dp(16),dp(8),dp(16),dp(8));EditText search=new EditText(this);search.setHint("搜索名称 / 商品编号");search.setSingleLine(true);layout.addView(search);ListView list=new ListView(this);layout.addView(list,new LinearLayout.LayoutParams(-1,dp(330)));AlertDialog dialog=new AlertDialog.Builder(this).setTitle("请选择手里的商品").setView(layout).setNegativeButton("稍后核对",null).create();List<Product> visible=new ArrayList<>();Runnable update=()->{visible.clear();String q=search.getText().toString().toLowerCase(Locale.ROOT);List<String> labels=new ArrayList<>();for(Product p:choices)if((p.name+" "+p.sku+" "+p.barcode).toLowerCase(Locale.ROOT).contains(q)){visible.add(p);labels.add(p.name+"\n"+p.sku+" · "+price(p)+"\n应到 "+p.expected+" · "+p.document+" · 第"+p.sourceRow+"行");}list.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,labels));};search.addTextChangedListener(watcher(update));list.setOnItemClickListener((a,v,pos,id)->{String productId=visible.get(pos).id;dialog.dismiss();try{select.select(productId);}catch(Exception e){error(e);}});update.run();dialog.show();}
    private TextWatcher watcher(Runnable change){return new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){change.run();}public void afterTextChanged(Editable s){}};}
    private void search(){LinearLayout l=column();l.setPadding(dp(18),dp(8),dp(18),dp(8));EditText e=new EditText(this);ScanMode mode=scanMode();e.setHint(mode==ScanMode.SMART?"输入条码、名称或编号":"完整输入"+mode.field);e.setSingleLine(true);l.addView(e);AlertDialog d=new AlertDialog.Builder(this).setTitle("查找商品").setView(l).setNegativeButton("返回",null).setPositiveButton("查找",null).create();d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String q=e.getText().toString().trim();if(q.isEmpty()){e.setError("请输入要查找的内容");return;}d.dismiss();if(mode!=ScanMode.SMART || !mode.matches(products,q).isEmpty()){barcode(q);return;}List<Product> fuzzy=new ArrayList<>();for(Product p:products){if((p.name+" "+p.sku+" "+p.barcode).toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)))fuzzy.add(p);}code=q;entering=true;selectedId="";input="1";scanPage();if(!fuzzy.isEmpty())choose(fuzzy,id->{selectedId=id;scanPage();});}));d.show();}
    private void details(Product p){rememberInput();StringBuilder info=new StringBuilder(p.name).append("\n\n编号：").append(p.sku).append("\n条码：").append(p.barcode.isEmpty()?"未提供":p.barcode).append("\n").append(price(p)).append("\n单位：").append(unit(p)).append("\n应到：").append(p.expected).append("   已到：").append(db.received(taskId,p.id)).append("\n\n来源：").append(taskName()).append("\n").append(p.sheet).append(" / ").append(p.document).append("\n原表第").append(p.sourceRow).append("行\n\n登记记录：");for(ReceiptStore.Event e:db.events(taskId))if(p.id.equals(e.productId))info.append("\n").append(e.time).append("  ").append(e.kind.equals("adjust")?"纠正 ":"本次 ").append(e.qty).append(e.undone?"（已撤销）":"");new AlertDialog.Builder(this).setTitle("商品详情").setMessage(info.toString()).setPositiveButton("返回",null).setNeutralButton("修改累计",(d,w)->editTotal(p)).show();}
    private void editTotal(Product p){EditText e=new EditText(this);e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);e.setSelectAllOnFocus(true);e.setText(String.valueOf(db.received(taskId,p.id)));AlertDialog d=new AlertDialog.Builder(this).setTitle("修改累计总数（不是增加）").setView(e).setNegativeButton("返回",null).setPositiveButton("保存",null).create();d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{try{long n=parseQuantity(e.getText().toString(),true);Runnable write=()->{db.setTotal(taskId,p.id,n);d.dismiss();render();};if(n>p.expected)confirm("修改后会多到 "+(n-p.expected),"确认这个累计数量？",write);else write.run();}catch(Exception ex){e.setError(ex.getMessage());}}));d.show();}
    private void history(){rememberInput();List<ReceiptStore.Event> events=db.events(taskId);List<String> names=new ArrayList<>();for(ReceiptStore.Event e:events){Product p=product(e.productId);names.add((p==null?e.code:p.name)+"\n"+e.time+" · "+(e.kind.equals("adjust")?"纠正 ":"本次 ")+e.qty+(e.undone?" · 已撤销":""));}if(events.isEmpty()){notice("还没有登记记录。");return;}new AlertDialog.Builder(this).setTitle("最近登记").setItems(names.toArray(new String[0]),(d,n)->{ReceiptStore.Event e=events.get(n);Product p=product(e.productId);if(p==null){resolve(e);return;}new AlertDialog.Builder(this).setTitle(p.name).setMessage("本次 "+e.qty+" · "+e.time+(e.undone?"\n已撤销":"")).setPositiveButton("查看详情",(a,b)->details(p)).setNegativeButton("返回",null).setNeutralButton(e.undone?"已撤销":"撤销这次",(a,b)->{if(!e.undone){try{db.undo(e.id);render();}catch(Exception ex){error(ex);}}}).show();}).show();}
    private void resolve(ReceiptStore.Event e){if(e.undone){notice("这笔记录已撤销。");return;}rememberInput();new AlertDialog.Builder(this).setTitle((e.scanIssue.isEmpty()?"":e.scanIssue+"\n")+"核对："+e.code+" · 数量 "+e.qty+(e.kind.equals("outside")?"（单外）":"")).setItems(new String[]{e.scanIssue.isEmpty()?"在单据里找商品":"人工归入商品（保留识别异常）","确认是单外商品","撤销这次"},(d,n)->{try{if(n==0){List<Product> matches=e.scanIssue.isEmpty()?ScanMode.SMART.matches(products,e.code):Collections.emptyList();choose(matches.isEmpty()?products:matches,id->{Product p=product(id);Runnable move=()->{db.assign(e.id,id);render();};if(db.received(taskId,id)+e.qty>p.expected)confirm("分配后会多到 "+(db.received(taskId,id)+e.qty-p.expected),"这笔数量会转入商品，不会重复增加。",move);else move.run();});}else if(n==1)confirm("确认不在本次单据里？","请先核对名称和编号，条码未找到不一定是单外商品。",()->{db.markOutside(e.id);render();});else{db.undo(e.id);render();}}catch(Exception ex){error(ex);}}).setNegativeButton("返回",null).show();}
    private void leaveEntry(boolean finish){rememberInput();Runnable next=()->{entering=false;if(finish)db.finish(taskId);query="";resultFilter="少货";results();};if(entering)confirm("这笔还没记下","放弃当前输入并查看清单？",next);else next.run();}
    private Map<String,Long> totals(){Map<String,Long> sums=new HashMap<>();for(ReceiptStore.Event e:db.events(taskId))if(!e.undone&&e.productId!=null&&!e.productId.isEmpty())sums.merge(e.productId,e.qty,Long::sum);return sums;}
    private void results(){screen="results";page("验货结果",taskName());Map<String,Long> sums=totals();int shortCount=0,over=0,done=0,unknown=0;for(Product p:products){long n=sums.getOrDefault(p.id,0L);if(n<p.expected)shortCount++;else if(n>p.expected)over++;else done++;}List<ReceiptStore.Event> pending=new ArrayList<>();for(ReceiptStore.Event e:db.events(taskId))if(!e.undone&&(e.productId==null||e.productId.isEmpty()))pending.add(e);unknown=pending.size();List<ReceiptStore.Event> issues=new ArrayList<>();for(ReceiptStore.Event e:db.events(taskId))if(!e.undone&&!e.scanIssue.isEmpty())issues.add(e);notice("已齐 "+done+" / "+products.size()+" 条\n少货 "+shortCount+" 条 · 多货 "+over+" 条 · 待核对/单外 "+unknown+" 笔"+(issues.isEmpty()?"":" · 收银识别异常 "+issues.size()+" 笔")+"\n"+(shortCount+over+unknown==0?(issues.isEmpty()?"核对全部相符":"数量已齐，请查看收银识别异常"):"仍有差异，请按下方清单核对"));button(body,"继续扫码",true,this::scanPage);button(body,"导出验货结果（CSV）",false,()->{Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE,"验货结果-"+taskId+".csv");startActivityForResult(i,EXPORT);});Spinner filter=new Spinner(this);String[] filters={"少货","多货","待核对 / 单外","全部","收银识别异常"};filter.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,filters));filter.setSelection(Arrays.asList(filters).indexOf(resultFilter));body.addView(filter);EditText search=new EditText(this);search.setHint("搜索名称、编号或条码");search.setSingleLine(true);search.setText(query);body.addView(search);LinearLayout list=column();body.addView(list);Runnable update=()->{list.removeAllViews();query=search.getText().toString();String q=query.toLowerCase(Locale.ROOT);if(resultFilter.equals("收银识别异常")){
        int shown=0;
        for(ReceiptStore.Event e:issues){
            Product assigned=product(e.productId);
            String label=e.scanIssue+" · "+e.code+" · 数量 "+e.qty+(assigned!=null?" · 人工归入 "+assigned.name:e.kind.equals("outside")?" · 单外":" · 待核对");
            if(!label.toLowerCase(Locale.ROOT).contains(q))continue;
            if(++shown<=100)button(list,label,false,()->{if(assigned!=null)details(assigned);else resolve(e);});
        }
        if(shown==0)text(list,"没有识别异常记录",16,MUTED,false);
        if(shown>100)text(list,"显示前100笔，可搜索条码或编号。",14,MUTED,false);
        return;
    }if(resultFilter.equals(filters[2])){for(ReceiptStore.Event e:pending)button(list,e.code+" · 数量 "+e.qty+(e.kind.equals("outside")?" · 单外":" · 待核对"),false,()->resolve(e));if(pending.isEmpty())text(list,"没有待核对记录",16,MUTED,false);return;}int count=0;for(Product p:products){long n=sums.getOrDefault(p.id,0L);if(resultFilter.equals("少货")&&n>=p.expected||resultFilter.equals("多货")&&n<=p.expected)continue;if(!(p.name+" "+p.sku+" "+p.barcode).toLowerCase(Locale.ROOT).contains(q))continue;count++;if(count<=100)button(list,p.name+"\n应到 "+p.expected+" · 已到 "+n+" · "+(n==p.expected?"已齐":n>p.expected?"多 "+(n-p.expected):"差 "+(p.expected-n)),false,()->details(p));}if(count==0)text(list,"这里没有商品",16,MUTED,false);if(count>100)text(list,"共"+count+"条，显示前100条。输入名称可快速定位。",14,MUTED,false);};filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(android.widget.AdapterView<?> a,View v,int pos,long id){resultFilter=filters[pos];update.run();}public void onNothingSelected(android.widget.AdapterView<?> a){}});search.addTextChangedListener(watcher(update));update.run();button(body,"返回单据列表",false,this::home);}
    private String csv(String s){if(s==null)s="";if(s.matches("^[\\s]*[=+@-].*"))s="'"+s;return "\""+s.replace("\"","\"\"")+"\"";}
    private void export(Uri uri){try(OutputStream stream=getContentResolver().openOutputStream(uri,"wt")){if(stream==null)throw new IOException("无法写入所选文件。");Writer out=new OutputStreamWriter(stream,StandardCharsets.UTF_8);out.write('\ufeff');out.write("商品名称,商品编号,条码,单位,应到,已到,差额(实到减应到),价格类型,原价,来源单据,状态,收银识别异常\r\n");Map<String,Long> sums=totals();
        List<ReceiptStore.Event> events=db.events(taskId);
        Map<String,Set<String>> diagnostics=new HashMap<>();
        for(ReceiptStore.Event event:events)if(!event.undone && event.productId!=null && !event.scanIssue.isEmpty())
            diagnostics.computeIfAbsent(event.productId,k->new LinkedHashSet<>()).add(event.scanIssue+" · "+event.code);
        for(Product p:products){long n=sums.getOrDefault(p.id,0L);out.write(csv(p.name)+","+csv(p.sku)+","+csv(p.barcode)+","+csv(p.unit)+","+p.expected+","+n+","+(n-p.expected)+","+csv(p.priceLabel)+","+csv(p.price)+","+csv(p.document)+","+csv(n==p.expected?"已齐":n>p.expected?"多货":"少货")+","+csv(String.join("；",diagnostics.getOrDefault(p.id,Collections.emptySet())))+"\r\n");}for(ReceiptStore.Event e:events)if(!e.undone&&(e.productId==null||e.productId.isEmpty()))out.write(csv("未归入商品")+",,"+csv(e.code)+",,,"+e.qty+",,,,,"+csv(e.kind.equals("outside")?"单外商品":"待核对")+","+csv(e.scanIssue)+"\r\n");out.flush();Toast.makeText(this,"验货结果已导出",Toast.LENGTH_LONG).show();}catch(Exception e){error(new IOException("导出未完成，请重新选择文件。"));}}
    private void about(){new AlertDialog.Builder(this).setTitle("到货验货 0.3.0 · 内测版").setMessage("原生安卓 · 离线使用\n支持 Android 8 及以上\n项目代码：Apache License 2.0\n\n扫码：ZXing core 3.5.4（Apache License 2.0）\n旧版Excel读取：JExcelAPI 2.6.12（LGPL 2.1）\n\n开源许可及第三方来源随安装包保留。\n本应用不要求网络或全盘文件权限。卸载会删除本机验货数据，请先导出需要的结果。\n\n真实扫码与微信接收请在手机上验收。").setPositiveButton("知道了",null).show();}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null)return;try{if(request==PICK&&data.getData()!=null)receive(data.getData());else if(request==SCAN){String value=data.getStringExtra("barcode");if(value!=null&&!value.isEmpty())barcode(value);}else if(request==EXPORT&&data.getData()!=null)export(data.getData());}catch(Exception e){error(e);}}
}
