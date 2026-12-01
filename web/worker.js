importScripts('./vendor/xlsx.full.min.js', './import.js');

// ponytail: normal single-volume XLSX only. ZIP64 needs a streaming reader.
function checkWorkbook(data) {
    const v = new DataView(data);
    if (v.byteLength < 8) throw Error('文件不完整');
    if (v.getUint32(0) === 0xd0cf11e0 && v.getUint32(4) === 0xa1b11ae1) return;
    if (v.getUint32(0) !== 0x504b0304) throw Error('请选择 .xls 或 .xlsx 单据');
    const u16 = p => v.getUint16(p, true), u32 = p => v.getUint32(p, true);
    let end = data.byteLength - 22;
    const min = Math.max(0, end - 65535);
    while (end >= min && !(u32(end) === 0x06054b50 && end + 22 + u16(end+20) === data.byteLength)) end--;
    if (end < min) throw Error('文件不完整，请重新下载');
    let p = u32(end+16), size = 0;
    const count = u16(end+10);
    if (u16(end+4) || u16(end+6) || u16(end+8) !== count || count >= 10000 || p + u32(end+12) !== end) throw Error('不支持此压缩格式');
    for (let i = 0; i < count; i++) {
        if (p+46 > end || u32(p) !== 0x02014b50) throw Error('文件目录损坏');
        size += u32(p+24);
        if (size > 64*1024*1024) throw Error('解压后超过64 MB，请拆分单据');
        p += 46 + u16(p+28) + u16(p+30) + u16(p+32);
    }
    if (p !== end) throw Error('文件目录不完整');
}
self.onmessage = ({data}) => {
    try {
        checkWorkbook(data);
        self.postMessage({rows:readWorkbookRows(data,'array')});
    } catch (e) { self.postMessage({error:e.message || '无法读取单据'}); }
};
