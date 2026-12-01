// Synthetic receipts for reproducible checks. No customer documents are needed.
const fs = require('node:fs');
const path = require('node:path');
const XLSX = require('./web/vendor/xlsx.full.min.js');

module.exports = function createFixtures(directory) {
    const header = ['商品名称', '对方商品编号', '条码', '数量', '零售价'];
    function write(name, sheets, type) {
        const book = XLSX.utils.book_new();
        sheets.forEach((rows, i) => XLSX.utils.book_append_sheet(book,
            XLSX.utils.aoa_to_sheet([header, ...rows]), '测试单据' + (i + 1)));
        const file = path.join(directory, name);
        fs.writeFileSync(file, Buffer.from(XLSX.write(book, {type:'array', bookType:type})));
        return file;
    }
    const single = Array.from({length:25}, (_, i) => [
        '测试商品' + i, 'TEST-' + i, i === 0 ? '6953706407526' : 'SINGLE-' + i,
        i === 0 ? 1 : i === 24 ? 19 : 3, 10
    ]);
    const sheets = Array.from({length:9}, () => []);
    for (let i = 0; i < 1256; i++) {
        const duplicate = i < 2;
        sheets[Math.min(8, Math.floor(i / 140))].push([
            '测试商品' + i, duplicate ? 'DDM-958-23' : 'TEST-' + i,
            duplicate ? '6975609591713' : 'COMBINED-' + i, 4,
            i === 0 ? 27 : i === 1 ? 270 : 10
        ]);
    }
    return [write('single.xls', [single], 'biff8'), write('combined.xlsx', sheets, 'xlsx')];
};
