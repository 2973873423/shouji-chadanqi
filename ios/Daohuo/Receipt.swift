import Foundation
import CryptoKit
import JavaScriptCore

struct Item: Codable, Identifiable {
    let id, name, sku, barcode, price, priceLabel, unit, sheet, document: String
    let line, expected: Int
    var scope: String { "\(sheet) / \(document)" }
    var displayPrice: String { price.isEmpty ? "原表未提供价格" : "\(priceLabel) ¥\(price)" }
}

struct Entry: Codable, Identifiable {
    var id = UUID()
    var date = Date()
    let code: String
    var itemID: String?
    let quantity: Int
    var outside = false
    var undone = false
    var adjustment = false
}

struct Receipt: Codable, Identifiable {
    let id, title: String
    let items: [Item]
    var entries: [Entry] = []
    var finished = false

    func totals() -> [String:Int] {
        var result: [String:Int] = [:]
        for e in entries where !e.undone {
            if let id = e.itemID { result[id, default: 0] += e.quantity }
        }
        return result
    }
    var unresolved: [Entry] { entries.filter { !$0.undone && $0.itemID == nil } }
    mutating func record(_ code: String, item: Item?, quantity: Int, correcting: Bool = false) throws {
        guard (0...1_000_000_000).contains(quantity), correcting || quantity > 0 else { throw Issue("请输入有效数量") }
        let old = item.flatMap { totals()[$0.id] } ?? 0
        let delta = correcting ? quantity - old : quantity
        guard old + delta <= 1_000_000_000 else { throw Issue("累计数量过大") }
        if delta != 0 {
            entries.append(Entry(code: code, itemID: item?.id, quantity: delta, adjustment: correcting))
            finished = false
        }
    }
    mutating func undo(_ id: UUID) throws {
        guard let i = entries.firstIndex(where: { $0.id == id }), !entries[i].undone else { return }
        if let item = entries[i].itemID {
            guard (0...1_000_000_000).contains(totals()[item, default: 0] - entries[i].quantity) else {
                throw Issue("此后已修改累计，请从商品详情纠正数量")
            }
        }
        entries[i].undone = true
        finished = false
    }
    mutating func resolve(_ id: UUID, to item: Item?) throws {
        guard let i = entries.firstIndex(where: { $0.id == id }), entries[i].itemID == nil, !entries[i].undone else { throw Issue("这笔记录已处理") }
        if let item, totals()[item.id, default: 0] + entries[i].quantity > 1_000_000_000 { throw Issue("累计数量过大") }
        entries[i].itemID = item?.id
        entries[i].outside = item == nil
        finished = false
    }
}

struct Issue: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}

struct Draft: Identifiable {
    let id, name: String
    let items: [Item]
    var scopes: [String] { Array(Set(items.map(\.scope))).sorted() }
}

enum Files {
    static func read(_ url: URL) throws -> Draft {
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        var coordinationError: NSError?
        var result: Result<Data, Error>?
        NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &coordinationError) { local in
            result = Result {
                let limit = 20 * 1024 * 1024
                let handle = try FileHandle(forReadingFrom: local)
                defer { try? handle.close() }
                guard let data = try handle.read(upToCount: limit + 1), data.count <= limit else { throw Issue("请使用20 MB以内的 Excel 单据") }
                return data
            }
        }
        if let coordinationError { throw coordinationError }
        guard let data = try result?.get() else { throw Issue("无法读取文件，请先在微信中下载") }
        let zip = data.starts(with: [0x50,0x4b,3,4])
        guard zip || data.starts(with: [0xd0,0xcf,0x11,0xe0,0xa1,0xb1,0x1a,0xe1]) else { throw Issue("请选择 .xls 或 .xlsx 单据") }
        if zip { try boundZip(data) }
        guard let js = JSContext() else { throw Issue("无法启动表格读取组件") }
        for resource in ["xlsx.full.min","import"] {
            guard let path = Bundle.main.url(forResource: resource, withExtension: "js") else { throw Issue("缺少 Excel 读取组件") }
            js.evaluateScript(try String(contentsOf: path, encoding: .utf8))
            if let e = js.exception { throw Issue(e.toString() ?? "组件加载失败") }
        }
        let value = js.objectForKeyedSubscript("importWorkbook")?.call(withArguments: [data.base64EncodedString()])
        if let e = js.exception { throw Issue(e.toString() ?? "无法识别表格") }
        guard let json = value?.toString()?.data(using: .utf8) else { throw Issue("表格内容无效") }
        let items = try JSONDecoder().decode([Item].self, from: json)
        return Draft(id: hash(data), name: url.lastPathComponent, items: items)
    }
    static func hash(_ data: Data) -> String { SHA256.hash(data: data).map { String(format:"%02x",$0) }.joined() }
    // ponytail: ordinary single-volume XLSX ZIPs only. ZIP64 requires a streaming reader.
    private static func boundZip(_ d: Data) throws {
        func u16(_ p: Int) -> Int { Int(d[p]) | Int(d[p+1]) << 8 }
        func u32(_ p: Int) -> Int { u16(p) | u16(p+2) << 16 }
        guard d.count >= 22 else { throw Issue("文件不完整") }
        guard let end = stride(from:d.count-22,through:max(0,d.count-65557),by:-1).first(where:{u32($0)==0x06054b50 && $0+22+u16($0+20)==d.count}) else { throw Issue("无效的 Excel 压缩文件") }
        var p = u32(end+16), total = 0
        guard u16(end+4)==0, u16(end+6)==0, u16(end+10)<10000, p+u32(end+12)==end else { throw Issue("不支持此压缩格式") }
        for _ in 0..<u16(end+10) {
            guard p+46<=end, u32(p)==0x02014b50 else { throw Issue("文件目录损坏") }
            total += u32(p+24)
            guard total<=64*1024*1024 else { throw Issue("解压后的表格超过64 MB，请拆分后导入") }
            p += 46+u16(p+28)+u16(p+30)+u16(p+32)
        }
        guard p==end else { throw Issue("文件目录不完整") }
    }
    static func directory() throws -> URL {
        let dir = try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true)
        return dir
    }
    static func load(_ id: String) throws -> Receipt {
        try JSONDecoder().decode(Receipt.self,from: Data(contentsOf:directory().appendingPathComponent(id+".json")))
    }
    static func save(_ receipt: Receipt) throws {
        // ponytail: one atomic snapshot per receipt. Move to SQLite if large tasks cause visible write delays.
        try JSONEncoder().encode(receipt).write(to:directory().appendingPathComponent(receipt.id+".json"),options:.atomic)
    }
    static func delete(_ id: String) throws {
        let path=try directory().appendingPathComponent(id+".json")
        guard path.deletingLastPathComponent().standardizedFileURL == (try directory()).standardizedFileURL else {
            throw Issue("单据标识无效")
        }
        if FileManager.default.fileExists(atPath:path.path) {try FileManager.default.removeItem(at:path)}
    }
    static func history() throws -> [String] {
        try FileManager.default.contentsOfDirectory(at:directory(),includingPropertiesForKeys:[.contentModificationDateKey])
            .filter{$0.pathExtension=="json"}.sorted {
                ((try? $0.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate) ?? .distantPast) >
                ((try? $1.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate) ?? .distantPast)
            }.map{$0.deletingPathExtension().lastPathComponent}
    }
    static func export(_ r: Receipt) throws -> URL {
        func quote(_ value:String)->String {
            let first=value.trimmingCharacters(in:.whitespacesAndNewlines).first
            let safe = first.map { "=+-@".contains($0) } == true ? "'"+value : value
            return "\""+safe.replacingOccurrences(of:"\"",with:"\"\"")+"\""
        }
        var lines=["商品名称,商品编号,条码,单位,应到,已到,差额,价格类型,价格,来源单据,状态"]
        let totals=r.totals()
        for p in r.items {
            let n=totals[p.id,default:0]
            lines.append([p.name,p.sku,p.barcode,p.unit,String(p.expected),String(n),String(n-p.expected),p.priceLabel,p.price,p.document,n==p.expected ? "已齐" : n>p.expected ? "多到" : "少货"].map(quote).joined(separator:","))
        }
        for e in r.unresolved {lines.append(["未归入商品","",e.code,"","",String(e.quantity),"","","","",e.outside ? "单外" : "待确认"].map(quote).joined(separator:","))}
        let url=FileManager.default.temporaryDirectory.appendingPathComponent("验货结果-"+String(r.id.prefix(8))+".csv")
        try ("\u{feff}"+lines.joined(separator:"\r\n")).write(to:url,atomically:true,encoding:.utf8)
        return url
    }
}
