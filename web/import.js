// Input is an Excel attachment. Keep each source row, including duplicate barcodes.
function importWorkbook(base64) {
    return JSON.stringify(readWorkbookRows(base64, "base64"));
}

function readWorkbookRows(input, type) {
    const workbook = XLSX.read(input, { type, cellHTML: false, cellFormula: false });
    const output = [];
    const aliases = {
        "商品全名":"name","商品名称":"name","品名":"name","名称":"name",
        "数量":"expected","应收数量":"expected","发货数量":"expected",
        "对方商品编号":"sku","商品编号":"sku","货号":"sku","编码":"sku","SKU":"sku",
        "条码":"barcode","商品条码":"barcode","条形码":"barcode",
        "单位":"unit","单价":"price","零售价":"price","进价":"price","批发价":"price",
        "行号":"line","序号":"line"
    };
    workbook.SheetNames.forEach((sheet, s) => {
        const cells = workbook.Sheets[sheet];
        if (!cells["!ref"]) return;
        const range = XLSX.utils.decode_range(cells["!ref"]);
        if ((range.e.r-range.s.r+1)*(range.e.c-range.s.c+1)>3000000)
            throw Error(sheet+" 表格范围过大，请拆分后导入");
        let columns = {}, document = sheet, priceLabel = "";
        for (let r=range.s.r; r<=range.e.r; r++) {
            const values = [], header = {};
            for (let c=range.s.c; c<=range.e.c; c++) {
                const cell = cells[XLSX.utils.encode_cell({r,c})];
                const text = cell ? String(cell.w ?? cell.v ?? "").trim() : "";
                if (text.length>8192) throw Error(sheet+" 单元格过长");
                values[c] = text;
                if (Object.prototype.hasOwnProperty.call(aliases,text)) header[aliases[text]]=c;
            }
            if (header.name!==undefined && header.expected!==undefined) {
                columns=header; priceLabel=values[header.price]||""; continue;
            }
            const first=values.find(v=>v);
            if (!first) continue;
            const doc=values.findIndex(v=>/^(单据编号|单号)[：:]?$/.test(v));
            if (doc>=0) {document=values[doc+1]||sheet; columns={}; continue;}
            if (columns.name===undefined) continue;
            if (/^折扣销售[（(]?\d*[）)]?$/.test(first)) {columns={};continue;}
            if (/^(合计|总计|小计|录单日期|经手人|部门|发货仓库|收款日期|摘要|附加说明|购买单位|制单人|备注)[：:]?$/.test(first)) continue;
            const get=k=>values[columns[k]]||"";
            const name=get("name"), sku=get("sku"), barcode=get("barcode");
            if (!name&&!sku&&!barcode&&!get("line") && (!get("expected") || (columns.line!==undefined &&
                values.every((v,i)=>!v || i===columns.expected || i===columns.price)))) continue;
            const quantityCell=cells[XLSX.utils.encode_cell({r,c:columns.expected})];
            const raw=quantityCell?.v;
            const expected=Number(raw);
            if (!name || raw==null || String(raw).trim()==="" || typeof raw==="boolean" || !Number.isInteger(expected) || expected<0 || expected>1e9)
                throw Error(sheet+" 第"+(r+1)+"行名称或数量无效");
            output.push({id:s+":"+(r+1),name,sku,barcode,expected,price:get("price"),priceLabel,unit:get("unit"),sheet,document,line:r+1});
            if (output.length>50000) throw Error("超过50000条商品，请拆分后导入");
        }
    });
    if (!output.length) throw Error("没有识别到商品名称和数量，请检查表头");
    return output;
}
