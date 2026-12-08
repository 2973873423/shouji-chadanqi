import SwiftUI
import UniformTypeIdentifiers

@main struct DaohuoApp: App {
    var body: some Scene {WindowGroup {ReceiptView().tint(Color(red:0.09,green:0.39,blue:0.30))}}
}

struct ReceiptView: View {
    @State private var receipt: Receipt?
    @State private var draft: Draft?
    @State private var scopes = Set<String>()
    @State private var history: [(id:String,name:String)] = []
    @State private var reading=false, picker=false, camera=false, results=false
    @State private var term="", code="", quantity="1", problem="", filter="少货"
    @State private var searchVisible=false, choosing=false
    @State private var selected:Item?, detail:Item?, candidates:[Item]=[]
    @State private var pendingID:UUID?, lastID:UUID?
    @State private var overage=false
    @State private var incoming: URL?
    @State private var csv: URL?
    @State private var deletingID: String?

    var body: some View {
        NavigationStack {
            Group {
                if reading {ProgressView("正在读取单据…")}
                else if let d=draft { preview(d) }
                else if let r=receipt { if results {report(r)} else {work(r)} }
                else {home}
            }
            .navigationTitle(draft != nil ? "确认单据" : results ? "验货结果" : receipt == nil ? "到货验货" : "扫码验货")
            .toolbar {
                if receipt != nil && draft == nil && code.isEmpty && !reading {
                    ToolbarItem(placement:.navigationBarLeading){Button(results ? "继续扫码":"单据列表"){if results {results=false}else{receipt=nil;refresh()}}}
                }
            }
        }
        .task { refresh() }
        .confirmationDialog("删除这张单据及全部验货记录？",isPresented:Binding(get:{deletingID != nil},set:{if !$0 {deletingID=nil}}),titleVisibility:.visible){
            Button("确认删除",role:.destructive){
                guard let id=deletingID else{return}
                deletingID=nil
                do {try Files.delete(id);refresh()} catch {problem=error.localizedDescription}
            }
        } message:{Text((history.first{$0.id==deletingID}?.name ?? "")+"\n删除后无法撤销，需要保留结果请先导出。")}
        .fileImporter(isPresented:$picker,allowedContentTypes:["xls","xlsx"].compactMap{UTType(filenameExtension:$0)},allowsMultipleSelection:false){ result in
            do {if let url=try result.get().first {open(url)}} catch {if (error as NSError).code != NSUserCancelledError {problem=error.localizedDescription}}
        }
        .onOpenURL {url in if code.isEmpty && draft==nil {open(url)} else {incoming=url}}
        .confirmationDialog("放弃当前未确认的输入并打开新单据？",isPresented: Binding(get:{incoming != nil},set:{if !$0 {incoming=nil}}),titleVisibility:.visible){
            Button("打开新单据"){if let url=incoming {incoming=nil;open(url)}}
        }
        .sheet(isPresented:$camera){NavigationStack{CameraScanner{value in camera=false;scan(value)}.navigationTitle("扫码").navigationBarTitleDisplayMode(.inline).toolbar{Button("返回"){camera=false}}}}
        .sheet(item:$detail){p in ItemDetail(item:p, receipt:receipt, correct:{n in try change{try $0.record(p.barcode,item:p,quantity:n,correcting:true)}}, undo:{id in try change{try $0.undo(id)}})}
        .alert("需要核对",isPresented:Binding(get:{!problem.isEmpty},set:{if !$0 {problem=""}})){Button("知道了"){problem=""}} message:{Text(problem)}
        .confirmationDialog("确认记录实际多到的数量？",isPresented:$overage,titleVisibility:.visible){Button("确认，记下"){commit(true)}}
    }

    private var home:some View {
        List {
            Button("选择 Excel 文件"){picker=true}.font(.headline)
            Section("微信里的单据"){Text("在微信打开文件，选择“用其他应用打开”后点“到货验货”。也可以先存到“文件”，再从这里选择。")}
            if !history.isEmpty {
                Section("继续验货"){
                    ForEach(history.map(\.id),id:\.self){id in
                        VStack(alignment:.leading){
                            Button(history.first{$0.id==id}?.name ?? id){do{receipt=try Files.load(id);reset()}catch{problem=error.localizedDescription}}
                            Button("删除单据",role:.destructive){deletingID=id}
                        }.buttonStyle(.borderless)
                    }
                }
            }
        }
    }
    private func refresh(){
        do { history=try Files.history().map{id in let r=try Files.load(id); return(id,r.title+(r.finished ? " · 已结束":""))} }
        catch {problem=error.localizedDescription}
    }
    private func open(_ url:URL){
        guard url.isFileURL,!reading else{return}
        reading=true
        Task { do {
            let d=try await Task.detached(priority:.userInitiated){try Files.read(url)}.value
            reset();draft=d;scopes=Set(d.scopes)
        } catch {problem=error.localizedDescription}; reading=false }
    }
    private func preview(_ d:Draft)->some View {
        List {
            Section(d.name){Text("\(d.items.count) 条商品 · \(d.scopes.count) 张单据")
                ForEach(d.scopes,id:\.self){s in Button{if scopes.contains(s){scopes.remove(s)}else{scopes.insert(s)}}label:{Label(s,systemImage:scopes.contains(s) ? "checkmark.square.fill":"square")}}
            }
            Button("开始验货"){do{
                let id=Files.hash(try JSONEncoder().encode([d.id]+scopes.sorted()))
                let url=try Files.directory().appendingPathComponent(id+".json")
                if FileManager.default.fileExists(atPath:url.path){receipt=try Files.load(id)}
                else {
                    let r=Receipt(id:id,title:d.name+" · "+(scopes.count==d.scopes.count ? "全部单据":scopes.sorted().joined(separator:"、")),items:d.items.filter{scopes.contains($0.scope)})
                    try Files.save(r);receipt=r
                }
                draft=nil;reset()
            } catch {problem=error.localizedDescription}}.disabled(scopes.isEmpty)
            Button("取消导入"){draft=nil}
        }
    }
    private func reset(){code="";quantity="1";selected=nil;pendingID=nil;lastID=nil;term="";choosing=false;searchVisible=false;results=false;csv=nil}
    private func change(_ edit:(inout Receipt)throws->Void)throws{
        guard var r=receipt else {throw Issue("请先打开单据")}
        try edit(&r);try Files.save(r);receipt=r;csv=nil
    }
    private func scan(_ value:String){
        guard let r=receipt else{return}
        code=value;quantity="1";term="";searchVisible=false;pendingID=nil
        candidates=r.items.filter{$0.barcode==value || $0.sku==value}
        selected=candidates.count==1 ? candidates[0]:nil
        choosing=candidates.count>1
    }
    private func commit(_ force:Bool=false){
        guard let r=receipt else{return}
        do{
            guard let n=Int(quantity), (1...1_000_000_000).contains(n) else{throw Issue("本次数量请输入正整数")}
            if let p=selected,!force,r.totals()[p.id,default:0]+n>p.expected{overage=true;return}
            let id=pendingID
            try change {if let id {guard let selected else{throw Issue("请选择商品")};try $0.resolve(id,to:selected)}else{try $0.record(code,item:selected,quantity:n)}}
            lastID=id ?? receipt?.entries.last?.id;clearInput()
        }catch{problem=error.localizedDescription}
    }
    private func clearInput(){code="";term="";quantity="1";selected=nil;pendingID=nil;choosing=false;searchVisible=false}
    private func itemSummary(_ p:Item,_ r:Receipt)->some View{
        let n=r.totals()[p.id,default:0]
        return VStack(alignment:.leading,spacing:7){Text(p.name).font(.headline);Text(p.displayPrice);Text("应到 \(p.expected) · 已到 \(n) · "+(n==p.expected ? "数量已齐":n>p.expected ? "多到 \(n-p.expected)":"还差 \(p.expected-n)")).font(.subheadline);Button("查看详情"){detail=p}}
    }
    private func work(_ r:Receipt)->some View{
        List {
            Section(r.title){
                if code.isEmpty {
                    Button {camera=true} label:{Label("扫描商品条码",systemImage:"barcode.viewfinder").font(.title3.bold())}
                    Button("输入条码 / 搜索商品"){searchVisible.toggle();term=""}
                } else {
                    if let p=selected {Text("单内商品 · 尚未记下").foregroundStyle(.secondary);itemSummary(p,r)}
                    else {Text(candidates.count>1 ? "这个码对应多条明细":"尚未匹配商品").font(.headline);Text(code)
                        Button("选择或查找商品"){choosing.toggle();term=""}}
                }
            }
            if searchVisible || choosing {
                Section("查找商品"){
                    TextField("条码、商品编号或名称",text:$term)
                    if searchVisible && !term.isEmpty {Button("按此条码查单"){scan(term)}}
                    let source=choosing && !candidates.isEmpty ? candidates:r.items
                    let hits=source.filter{term.isEmpty || "\($0.name) \($0.sku) \($0.barcode)".localizedCaseInsensitiveContains(term)}
                    ForEach(hits){p in Button{selected=p;if code.isEmpty{code=p.barcode.isEmpty ? p.sku:p.barcode;if code.isEmpty{code=p.name}};choosing=false;searchVisible=false;term=""}label:{VStack(alignment:.leading){Text(p.name);Text("\(p.sku) · \(p.displayPrice) · 应到 \(p.expected)\n\(p.document) · 第\(p.line)行").font(.caption)}}}
                }
            }
            if !code.isEmpty {
                Section(pendingID==nil ? "这次到了多少？":"将已登记数量转入商品"){
                    TextField("本次数量",text:$quantity,onEditingChanged:{editing in
                        if editing && quantity=="1" {quantity=""}
                        if !editing && quantity.isEmpty {quantity="1"}
                    }).keyboardType(.numberPad).disabled(pendingID != nil)
                    Text(selected?.unit.isEmpty == false ? selected!.unit:"按单据口径登记").font(.caption)
                    Button(selected==nil ? "先记下，稍后核对":"记下，继续扫"){commit()}.disabled(pendingID != nil && selected==nil)
                    Button("取消这次"){clearInput()}
                }
            } else {
                if let id=lastID,let e=r.entries.first(where:{$0.id==id}){
                    Section(e.undone ? "本次已撤销":"已记下 · 本次 \(e.quantity)"){
                        if let p=r.items.first(where:{$0.id==e.itemID}){itemSummary(p,r)}else{Text("\(e.code) · 待核对")}
                        if !e.undone {Button("撤销本次"){do{try change{try $0.undo(id)}}catch{problem=error.localizedDescription}}}
                    }
                }
                Button("查看验货清单"){results=true;term=""}
                Button("结束本轮，查看差异"){do{try change{$0.finished=true};results=true;term=""}catch{problem=error.localizedDescription}}
            }
        }
    }
    private func report(_ r:Receipt)->some View{
        let counts=r.totals()
        let shortage=r.items.filter{counts[$0.id,default:0]<$0.expected}
        let over=r.items.filter{counts[$0.id,default:0]>$0.expected}
        let pending=r.unresolved
        let visible=(filter=="少货" ? shortage:filter=="多货" ? over:r.items).filter{term.isEmpty || "\($0.name) \($0.sku) \($0.barcode)".localizedCaseInsensitiveContains(term)}
        return List {
            Section(r.title){Text(shortage.isEmpty && over.isEmpty && pending.isEmpty ? "核对全部相符":"少货 \(shortage.count) 条 · 多到 \(over.count) 条\n待核对或单外 \(pending.count) 笔")
                if let csv{ShareLink(item:csv){Label("分享验货结果 CSV",systemImage:"square.and.arrow.up")}}
                else {Button("导出验货结果"){do{csv=try Files.export(r)}catch{problem=error.localizedDescription}}}
            }
            Picker("筛选",selection:$filter){ForEach(["少货","多货","需核对","全部"],id:\.self){Text($0)}}.pickerStyle(.segmented)
            if filter=="需核对" {
                ForEach(pending){e in Section{Text("\(e.code) · 数量 \(e.quantity) · "+(e.outside ? "已确认单外":"待核对"))
                    Button("分配到单内商品"){code=e.code;pendingID=e.id;quantity=String(e.quantity);selected=nil;candidates=r.items.filter{$0.barcode==e.code || $0.sku==e.code};choosing=true;term="";results=false}
                    if !e.outside{Button("确认这笔是单外商品"){do{try change{try $0.resolve(e.id,to:nil)}}catch{problem=error.localizedDescription}}}
                    Button("撤销这笔"){do{try change{try $0.undo(e.id)}}catch{problem=error.localizedDescription}}
                }}
            } else {TextField("搜索商品",text:$term);ForEach(visible){p in Button{detail=p}label:{VStack(alignment:.leading){Text(p.name);Text("应到 \(p.expected) · 已到 \(counts[p.id,default:0])").font(.caption)}}}}
        }
    }
}

struct ItemDetail:View {
    let item:Item
    let receipt:Receipt?
    let correct:(Int)throws->Void
    let undo:(UUID)throws->Void
    @Environment(\.dismiss) private var dismiss
    @State private var editing=false, total="", message="", confirmOver=false
    var body: some View{
        NavigationStack{List{Section(item.name){Text("编号 \(item.sku)");Text("条码 \(item.barcode)");Text(item.displayPrice);Text("应到 \(item.expected) · 已到 \(receipt?.totals()[item.id] ?? 0)");Text("\(item.document) · \(item.sheet) 第\(item.line)行")}
            Section("登记记录"){ForEach((receipt?.entries ?? []).filter{$0.itemID==item.id}.reversed()){e in
                Text("\(e.date.formatted()) · \(e.adjustment ? "纠正":"登记") \(e.quantity)"+(e.undone ? " · 已撤销":""))
                if !e.undone{Button("撤销这次"){do{try undo(e.id);dismiss()}catch{message=error.localizedDescription}}}
            }}
            if editing{TextField("修改后的累计总数",text:$total).keyboardType(.numberPad);Button("保存累计数量"){if let n=Int(total), n>item.expected{confirmOver=true}else{save()}}}
            else{Button("修改累计数量"){total=String(receipt?.totals()[item.id] ?? 0);editing=true}}
            if !message.isEmpty{Text(message).foregroundColor(.red)}
        }.navigationTitle("商品详情").toolbar{Button("返回"){dismiss()}}}
        .confirmationDialog("修改后的数量超过应到，确认保存？",isPresented:$confirmOver){Button("保存"){save()}}
    }
    private func save(){do{guard let n=Int(total) else{throw Issue("请输入整数")};try correct(n);dismiss()}catch{message=error.localizedDescription}}
}
