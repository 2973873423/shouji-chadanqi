// node ios/check-import.cjs single.xls combined.xlsx
const fs=require("node:fs"), vm=require("node:vm"), assert=require("node:assert/strict"), path=require("node:path");
const context=vm.createContext({});
for(const file of ["xlsx.full.min.js","import.js"])
    vm.runInContext(fs.readFileSync(path.join(__dirname,"Daohuo",file),"utf8"),context);
function read(file){return JSON.parse(context.importWorkbook(fs.readFileSync(file).toString("base64")))}
const os=require("node:os"), scratch=fs.mkdtempSync(path.join(os.tmpdir(),"daohuo-import-"));
let a,b;
try {
    const args=process.argv.slice(2);
    [a,b]=(args.length ? args : require("../check-fixtures.cjs")(scratch)).map(read);
} finally { fs.rmSync(scratch,{recursive:true,force:true}); }
assert.equal(a.length,25);assert.equal(a.reduce((n,r)=>n+r.expected,0),89);
assert.equal(a[0].barcode,"6953706407526");assert.equal(a[0].priceLabel,"零售价");
assert.equal(b.length,1256);assert.equal(new Set(b.map(r=>r.document)).size,9);
assert.equal(new Set(b.map(r=>r.id)).size,1256);
assert.deepEqual(b.filter(r=>r.barcode==="6975609591713").map(r=>Number(r.price)).sort((a,b)=>a-b),[27,270]);
console.log("PASS: both workbooks, 25/1256 items, 89 units, nine documents, distinct same-code prices");
