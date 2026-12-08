'use strict';
const $ = id => document.getElementById(id);
const limit = 1000000000;
let db, task, rows = [], events = [], draft, last, totals = new Map(), rowById = new Map();
let writing = false, scanning = 0, stream, controls, view = 'scan';
const scopeOf = row => JSON.stringify([row.sheet, row.document]);
const scopeLabel = key => [...new Set(JSON.parse(key))].join(' / ');
const price = r => r.price ? (r.priceLabel || '价格') + ' ¥' + r.price : '原表未提供价格';
const count = r => totals.get(r.id) || 0;
const lastTaskKey = 'daohuo.last-task';
const draftKey = id => 'daohuo.draft.' + id;
function rememberDraft() {
    if (!draft) return;
    const {id,code,row,qty} = draft;
    try { localStorage.setItem(draftKey(task.id),JSON.stringify({id,code,row,qty})); }
    catch { showError(Error('当前窗口无法保存待登记输入，请保持页面打开并点「记下这笔」。')); }
}
function forgetDraft() {
    if (!draft || !task) return;
    const key=draftKey(task.id);
    const saved=localStorage.getItem(key);
    if (saved && JSON.parse(saved).id===draft.id) localStorage.removeItem(key);
}
const difference = r => count(r) === r.expected ? '已到齐' : count(r) < r.expected ? '还差 ' + (r.expected-count(r)) : '多到 ' + (count(r)-r.expected);
function el(tag, text, cls) {
    const node = document.createElement(tag);
    if (text != null) node.textContent = text;
    if (cls) node.className = cls;
    return node;
}
function run(fn) {
    return (...args) => { Promise.resolve().then(() => fn(...args)).catch(showError); };
}
function showError(e) {
    $('error').textContent = e.message || String(e);
    $('error').hidden = false;
    if ($('dialog').open) {
        const p = el('p', $('error').textContent, 'err');
        p.setAttribute('role','alert'); $('body').prepend(p);
    }
}
function button(text, action, cls) {
    const b = el('button', text, cls); b.onclick = run(() => action()); return b;
}
function entry(parent, text, subtitle, action) {
    const b = button(text, action, 'entry'); b.append(el('small', subtitle)); parent.append(b);
}
function dialog(title, ...nodes) {
    $('heading').textContent = title; $('body').replaceChildren(...nodes);
    if (!$('dialog').open) $('dialog').showModal();
}
function closeDialog() { stopCamera(); $('dialog').close(); }
$('close').onclick = closeDialog;
$('dialog').oncancel = stopCamera;
function get(store, key) {
    return new Promise((resolve,reject) => {
        const s = db.transaction(store).objectStore(store);
        const req = key === undefined ? s.getAll() : s.get(key);
        req.onsuccess = () => resolve(req.result); req.onerror = () => reject(req.error);
    });
}
async function loadHistory() {
    const jobs = await get('jobs');
    const area = $('history'); area.replaceChildren();
    if (jobs.length) area.append(el('h2','继续验货'));
    for (const j of jobs.sort((a,b) => b.time-a.time)) {
        entry(area, j.name, j.label + ' · ' + new Date(j.time).toLocaleString(), () => openTask(j.id));
        const remove = button('删除单据', () => confirmAction('删除这张单据？',
            j.name + ' · ' + j.label + '。该任务的验货记录和未提交输入将永久删除，需要保留结果请先导出。',
            '确认删除', () => deleteTask(j.id)));
        remove.setAttribute('aria-label','删除单据 ' + j.name + ' ' + j.label);
        area.append(remove);
    }
}
async function deleteTask(id) {
    if (writing) return;
    writing = true;
    try {
        await new Promise((resolve,reject) => {
            const tx = db.transaction(['jobs','events','books'],'readwrite',{durability:'strict'});
            const jobs = tx.objectStore('jobs'), req = jobs.getAll();
            req.onsuccess = () => {
                const target = req.result.find(j => j.id === id);
                jobs.delete(id); tx.objectStore('events').delete(id);
                if (target && !req.result.some(j => j.id !== id && j.hash === target.hash))
                    tx.objectStore('books').delete(target.hash);
            };
            tx.oncomplete = resolve;
            tx.onabort = () => reject(Error('删除未完成，请重试'));
        });
        localStorage.removeItem(draftKey(id));
        if (localStorage.getItem(lastTaskKey) === id) localStorage.removeItem(lastTaskKey);
        closeDialog(); await loadHistory();
    } finally { writing = false; }
}
function parseFile(buffer) {
    return new Promise((resolve,reject) => {
        const worker = new Worker('./worker.js');
        const timer = setTimeout(() => finish(null, '导入超时，请拆分单据后重试'), 60000);
        function finish(data, error) {
            clearTimeout(timer); worker.terminate();
            if (error) reject(Error(error)); else resolve(data);
        }
        worker.onerror = () => finish(null, '读取组件无法运行，请重新打开网页');
        worker.onmessage = ({data}) => finish(data.rows, data.error);
        worker.postMessage(buffer,[buffer]);
    });
}
let importing = false;
$('file').onchange = run(async () => {
    const file = $('file').files[0];
    if (!file || importing) return;
    importing = true; $('file').disabled = true; $('history').inert = true;
    $('error').hidden = true; $('scopes').replaceChildren(); $('status').textContent = '正在读取单据…';
    try {
        if (file.size > 20*1024*1024) throw Error('请选择20 MB以内的单据');
        let data;
        try { data = await file.arrayBuffer(); }
        catch { throw Error('手机无法读取所选文件，请先下载并存储到「文件」后重新选择。'); }
        const digest = await crypto.subtle.digest('SHA-256', data);
        const hash = Array.from(new Uint8Array(digest), x => x.toString(16).padStart(2,'0')).join('');
        const items = await get('books',hash) || await parseFile(data);
        const scopes = [...new Set(items.map(scopeOf))];
        const area = $('scopes');
        area.append(el('h2',file.name), el('p',items.length+' 行商品 · '+scopes.length+' 张单据'));
        if (scopes.length > 1) area.append(el('p','勾选本次到店的单据', 'hint'));
        const checks = scopes.map(key => {
            const label = el('label', null, 'option'), input = el('input');
            input.type = 'checkbox'; input.checked = true;
            label.append(input,document.createTextNode(scopeLabel(key)));
            if (scopes.length > 1) area.append(label);
            return input;
        });
        area.append(button('开始验货',async () => {
            if (writing) return;
            const selected = scopes.filter((key,i) => checks[i].checked);
            if (!selected.length) throw Error('请至少勾选一张单据');
            const id = hash + ':' + scopes.map((key,i) => checks[i].checked ? i : '').filter(i => i !== '').join(',');
            const label = selected.length === 1 ? scopeLabel(selected[0]) : selected.length+' 张单据';
            const j = {id,name:file.name,hash,selected,label,time:Date.now(),version:0};
            writing = true;
            try {
                await new Promise((resolve,reject) => {
                    const tx = db.transaction(['books','jobs'],'readwrite');
                    const jobs = tx.objectStore('jobs'), req = jobs.get(id);
                    req.onsuccess = () => {
                        if (!req.result) { tx.objectStore('books').put(items,hash); jobs.add(j); }
                    };
                    tx.oncomplete = resolve; tx.onabort = () => reject(tx.error || Error('单据未保存'));
                });
                await openTask(id);
            } finally { writing = false; }
        },'primary'));
    } finally {
        $('file').value = ''; $('file').disabled = false; $('history').inert = false; importing = false; $('status').textContent = '';
    }
});
async function openTask(id) {
    const tx = db.transaction(['jobs','events']);
    const read = req => new Promise((resolve,reject) => {
        req.onsuccess = () => resolve(req.result); req.onerror = () => reject(req.error);
    });
    const [j, ledger] = await Promise.all([read(tx.objectStore('jobs').get(id)),read(tx.objectStore('events').get(id))]);
    if (!j) { await home(); throw Error('这张单据已删除'); }
    const items = await get('books', j.hash), selected = new Set(j.selected);
    rows = items.filter(r => selected.has(scopeOf(r)));
    rowById = new Map(rows.map(r => [r.id,r])); task = j; events = ledger || []; draft = null;
    last = events.length ? events[events.length-1].id : null;
    localStorage.setItem(lastTaskKey,id);
    const stored=localStorage.getItem(draftKey(id));
    if (stored) {
        const saved=JSON.parse(stored);
        // A process can stop after IndexedDB commits and before the draft is cleared.
        if (events.some(e=>e.id===saved.id)) localStorage.removeItem(draftKey(id));
        else draft={...saved,matches:matchesFor(saved.code)};
    }
    $('home').hidden = $('work').hidden = false; $('start').hidden = true; $('error').hidden = true;
    $('scopes').replaceChildren(); $('title').textContent = j.name + ' · ' + j.label;
    view = 'scan'; render();
}
// ponytail: one ledger per receipt. Switch to indexed event rows if long sessions make writes slow.
async function save(next, recent) {
    if (writing) return;
    writing = true;
    try {
        const updated = {...task, time:Date.now(), version:task.version+1};
        let conflict = false;
        await new Promise((resolve,reject) => {
            const tx = db.transaction(['jobs','events'],'readwrite',{durability:'strict'}), jobs = tx.objectStore('jobs');
            const req = jobs.get(task.id);
            req.onsuccess = () => {
                if (!req.result || req.result.version !== task.version) { conflict = true; tx.abort(); return; }
                jobs.put(updated); tx.objectStore('events').put(next,task.id);
            };
            tx.oncomplete = resolve;
            tx.onabort = () => reject(Error(conflict ? '另一窗口已更新此单，请重新打开单据核对后再登记。' : '未保存，请检查手机可用空间后重试。'));
        });
        task = updated; events = next; forgetDraft(); draft = null; last = recent;
        closeDialog(); $('error').hidden = true; render();
    } finally { writing = false; }
}
function render() {
    totals = new Map();
    for (const e of events) if (!e.undone && e.row) totals.set(e.row,(totals.get(e.row)||0)+e.qty);
    const done = rows.filter(r => count(r) === r.expected).length;
    const pending = events.filter(e => !e.undone && !e.row && !e.outside).length;
    $('summary').replaceChildren(el('p','已到齐 '+done+' / '+rows.length+' 行'+(pending ? ' · 待核对 '+pending+' 笔' : ''),'stat'));
    const report = view === 'report';
    $('scanActions').hidden = report || !!draft; $('reviewActions').hidden = report || !!draft;
    $('report').hidden = !report; $('result').replaceChildren();
    if (report) { reportView(); return; }
    if (draft) draftCard();
    else if (last) {
        const e = events.find(e => e.id === last), r = rowById.get(e.row);
        const card = el('article',null,'card'); $('result').append(card);
        card.append(el('h2',e.undone ? '本次已撤销' : '已记下 '+e.qty+(r?.unit || '')),
            el('p',r ? r.name : e.code),el('p', r ? price(r)+' · 已到 '+count(r)+' / '+r.expected+' · '+difference(r) : e.outside ? '已列为单外商品' : '待核对，尚未计入商品'));
        if (!e.undone) card.append(button(r?'查看详情':'核对这笔',() => r ? detail(r) : resolveEvent(e)), button('撤销本次',() => undo(e)));
    }
}
function matchesFor(code) {return rows.filter(r => r.barcode === code || r.sku === code);}
function lookup(raw) {
    const code = raw.trim(); if (!code) throw Error('请输入条码或商品编号');
    const matches = matchesFor(code);
    draft = {id:crypto.randomUUID(),code, row:matches.length===1 ? matches[0].id : null, qty:'1', matches};
    rememberDraft();
    closeDialog(); render();
    if (matches.length > 1) choose(matches, pick, '同码多款，请选手里的商品');
}
function pick(r) {
    if (!draft) draft = {id:crypto.randomUUID(),code:r.barcode || r.sku,qty:'1',matches:[]};
    draft.row = r.id; rememberDraft(); closeDialog(); render();
}
function choose(items, action, title) {
    const input = el('input'); input.placeholder = '搜商品名、编号或条码'; input.setAttribute('aria-label',input.placeholder);
    const results = el('div');
    const update = () => {
        results.replaceChildren(); const q = input.value.trim().toLowerCase();
        const found = items.filter(r => [r.name,r.sku,r.barcode].some(x=>x.toLowerCase().includes(q)));
        for (const r of found.slice(0,40)) entry(results,r.name,price(r)+' · 编号 '+(r.sku||'—')+' · '+r.document+' 第'+r.line+'行',() => action(r));
        if (!found.length || found.length>40) results.append(el('p',found.length?'请搜索缩小范围，目前显示前40行。':'没有找到商品','hint'));
    };
    input.oninput = update; update(); dialog(title,input,results);
}
$('manual').onclick = () => {
    const form = el('form'), input = el('input'), submit = el('button','查单','primary');
    input.placeholder = '条码或商品编号'; input.setAttribute('aria-label',input.placeholder);
    input.autocapitalize = 'off'; input.autocomplete = 'off'; input.maxLength = 256;
    form.append(input,submit); form.onsubmit = e => {e.preventDefault(); run(() => lookup(input.value))();};
    dialog('输入包装上的条码或编号',form); input.focus();
};
$('search').onclick = () => choose(rows,pick,'选择商品');
function draftCard() {
    const r = rowById.get(draft.row), card = el('article',null,'card');
    $('result').append(card);
    card.append(el('h2',r ? r.name : draft.matches.length ? '同码多款，待选商品' : '单内未匹配此码'),
        el('p',r ? price(r)+' · 已到 '+count(r)+' / '+r.expected : draft.code, r?'price':'warn'));
    card.append(r ? button('查看详情',() => detail(r,false)) : button('选择单内商品',() => choose(draft.matches.length?draft.matches:rows,pick,'选择商品')));
    const quantity = el('input'); quantity.id='quantity'; quantity.inputMode='numeric'; quantity.value=draft.qty;
    quantity.setAttribute('aria-label','本次数量'); quantity.oninput = () => {draft.qty=quantity.value;rememberDraft();};
    const step = d => { quantity.value = draft.qty = String(Math.max(1,Math.min(limit,(Number(quantity.value)||0)+d))); rememberDraft(); };
    const group = el('div',null,'qty'); group.append(button('−',()=>step(-1)),quantity,button('＋',()=>step(1)));
    card.append(el('h3','本次数量'+(r?.unit?'（'+r.unit+'）':'')),group,
        button(r?'记下这笔':'先记数量，稍后核对',commit,'primary'),button('取消这笔',()=>{forgetDraft();draft=null;render();}));
}
function integer(raw, min) {
    const n=Number(raw);
    if (!/^[0-9]+$/.test(raw) || n<min || n>limit) throw Error('数量应为 '+min+' 至 10 亿的整数');
    return n;
}
function confirmAction(title,message,label,action) {
    dialog(title,el('p',message),button(label,action,'primary'));
}
async function commit(force=false) {
    if (!draft || writing) return;
    const qty = integer(draft.qty,1), r = rowById.get(draft.row);
    if (r && count(r)+qty>limit) throw Error('累计数量超过10亿');
    if (r && count(r)+qty>r.expected && !force) {
        confirmAction('将多到 '+(count(r)+qty-r.expected),'请核对本次到货数量。','确认数量，记下',()=>commit(true)); return;
    }
    const e = {id:draft.id,row:draft.row,code:draft.code,qty,time:Date.now()};
    await save([...events,e],e.id);
}
function detail(r,editable=true) {
    const nodes = [el('h2',r.name),el('p',price(r)),el('p','编号 '+(r.sku||'未提供')+' · 条码 '+(r.barcode||'未提供')),
        el('p','单据 '+r.document+' · '+r.sheet+' 第'+r.line+'行'),el('p','已到 '+count(r)+' / 应到 '+r.expected+' '+r.unit+' · '+difference(r),'stat')];
    if (editable) nodes.push(button('修改累计数量',() => {
        const n = el('input'); n.value = String(count(r)); n.inputMode='numeric'; n.setAttribute('aria-label','修改累计数量');
        dialog('修改累计数量',el('p',r.name),n,button('保存累计',() => {
            const value = integer(n.value,0), delta=value-count(r);
            if (!delta) { closeDialog(); return; }
            const e={id:crypto.randomUUID(),row:r.id,code:r.barcode||r.sku,qty:delta,adjust:true,time:Date.now()};
            const apply=()=>save([...events,e],null);
            if (value>r.expected) confirmAction('修改后会多到 '+(value-r.expected),r.name,'确认修改',apply);
            else return apply();
        },'primary'));
    }));
    dialog('商品详情',...nodes);
}
function undo(e) {
    const r=rowById.get(e.row);
    if (r && (count(r)-e.qty<0 || count(r)-e.qty>limit)) throw Error('累计已被修改，请在商品详情里纠正数量');
    return save(events.map(x=>x.id===e.id ? {...x,undone:true} : x),e.id);
}
function resolveEvent(e) {
    function assign(r) {
        const apply=()=>save(events.map(x=>x.id===e.id ? {...x,row:r?.id || null,outside:!r} : x),e.id);
        if (r && count(r)+e.qty>limit) throw Error('累计数量超过10亿');
        if (r && count(r)+e.qty>r.expected) confirmAction('分配后会多到 '+(count(r)+e.qty-r.expected),r.name,'确认分配',apply);
        else return apply();
    }
    const matches=rows.filter(r=>r.barcode===e.code || r.sku===e.code);
    dialog('核对这笔到货',el('p',e.code+' · '+e.qty),
        button('选择单内商品',()=>choose(matches.length?matches:rows,assign,'归入哪款商品？'),'primary'),
        button('确认是单外商品',()=>assign(null)),button('撤销这笔',()=>undo(e)));
}
function stopCamera() {
    scanning++;
    controls?.stop(); controls = null;
    stream?.getTracks().forEach(t => t.stop()); stream = null;
}
async function camera() {
    if (draft || writing) return;
    $('error').hidden = true;
    if (!navigator.mediaDevices?.getUserMedia) throw Error('请用 Safari 打开 HTTPS 链接，或点「手输条码或编号」');
    stopCamera(); const ticket = scanning;
    const video = el('video'); video.autoplay = video.muted = video.playsInline = true;
    video.setAttribute('playsinline','');
    dialog('对准商品条码',video,el('p','让整条条码进入画面，稍微拉开距离。','hint'));
    try {
        const media = await navigator.mediaDevices.getUserMedia({audio:false,video:{facingMode:{ideal:'environment'},width:{ideal:1280},height:{ideal:720}}});
        if (ticket !== scanning) { media.getTracks().forEach(t=>t.stop()); return; }
        stream = media;
        const reader = new ZXingBrowser.BrowserMultiFormatReader();
        const handle = await reader.decodeFromStream(media,video,(result,err,handle) => {
            if (ticket !== scanning || !result) return;
            controls = handle; lookup(result.getText());
        });
        if (ticket === scanning) controls = handle;
        else handle.stop();
    } catch (e) {
        if (ticket !== scanning) return;
        closeDialog();
        throw Error(e.name === 'NotAllowedError' ? '未取得相机权限。请在 Safari 的网站设置中允许相机，或手输条码。' : '相机未能启动，请关闭其他占用相机的应用后重试，或手输条码。');
    }
}
$('camera').onclick = run(camera);
function suspendCamera() {
    if ($('dialog').open && $('body').querySelector('video')) closeDialog();
}
addEventListener('pagehide',suspendCamera);
document.addEventListener('visibilitychange',()=>{ if(document.hidden) suspendCamera(); });
$('recent').onclick = () => {
    const area=el('div'), active=events.filter(e=>!e.undone).reverse();
    for (const e of active.slice(0,100)) {
        const r=rowById.get(e.row), subtitle=new Date(e.time).toLocaleTimeString()+' · '+(e.adjust?'累计调整 ':'本次数量 ')+e.qty;
        entry(area,r?.name || e.code,subtitle,()=>dialog('登记记录',el('p',r?.name || e.code),el('p',subtitle),
            button(r?'查看商品详情':'核对这笔',()=>r?detail(r):resolveEvent(e)),button('撤销这笔',()=>undo(e))));
    }
    dialog('最近登记',active.length?area:el('p','还没有登记记录'));
};
function reportView() {
    const area=$('report'); area.replaceChildren();
    const select=el('select'), search=el('input'), list=el('div');
    select.setAttribute('aria-label','筛选到货状态'); search.placeholder='搜索商品或条码'; search.setAttribute('aria-label',search.placeholder);
    const groups=[
        ['少货',rows.filter(r=>count(r)<r.expected)],['多到',rows.filter(r=>count(r)>r.expected)],
        ['待核对',events.filter(e=>!e.row&&!e.undone&&!e.outside)],['单外',events.filter(e=>e.outside&&!e.undone)],['全部商品',rows]
    ];
    for(const [name,items] of groups) select.add(new Option(name+'（'+items.length+'）',name));
    select.value=groups.some(([n])=>n===reportFilter)?reportFilter:'少货';
    area.append(el('h2','到货清单'),select,search,list,button('导出验货结果',exportFile,'primary'),button('继续扫码',()=>{view='scan';render();}));
    let shown=50;
    function update() {
        list.replaceChildren(); reportFilter=select.value;
        const items=groups.find(([name])=>name===select.value)[1],q=search.value.trim().toLowerCase();
        const found=items.filter(x=>[x.name,x.sku,x.barcode,x.code].some(v=>v?.toLowerCase().includes(q)));
        for(const x of found.slice(0,shown)) {
            if (x.name) entry(list,x.name,price(x)+' · 已到 '+count(x)+' / '+x.expected+' · '+difference(x),()=>detail(x));
            else entry(list,x.code,'本次数量 '+x.qty,()=>resolveEvent(x));
        }
        if (shown<found.length) list.append(button('显示更多',()=>{shown+=50;update();}));
        if (!found.length) list.append(el('p','此筛选下没有记录','hint'));
    }
    select.onchange=search.oninput=()=>{shown=50;update();}; update();
}
let reportFilter='少货';
$('list').onclick=()=>{view='report';reportFilter='少货';render();};
async function exportFile() {
    const data=[['商品名称','商品编号','条码','单位','应到','已到','差额','价格类型','价格','工作表','来源单据','行号','状态']];
    for(const r of rows) data.push([r.name,r.sku,r.barcode,r.unit,r.expected,count(r),count(r)-r.expected,r.priceLabel,r.price,r.sheet,r.document,r.line,difference(r)]);
    for(const e of events.filter(e=>!e.undone&&!e.row)) data.push(['未归入商品','',e.code,'','',e.qty,'','','','','','',e.outside?'单外':'待核对']);
    function field(value) {
        let s=String(value);
        if(typeof value==='string' && /^[\s]*[=+\-@]/.test(s)) s="'"+s;
        return '"'+s.replace(/"/g,'""')+'"';
    }
    const csv='\uFEFF'+data.map(row=>row.map(field).join(',')).join('\r\n');
    const file=new File([csv],task.name.replace(/\.xlsx?$/i,'')+'-验货结果.csv',{type:'text/csv;charset=utf-8'});
    if(navigator.canShare?.({files:[file]})) {
        try {await navigator.share({files:[file]});return;} catch(e){if(e.name==='AbortError')return;}
    }
    const url=URL.createObjectURL(file),a=el('a');a.href=url;a.download=file.name;document.body.append(a);a.click();a.remove();
    setTimeout(()=>URL.revokeObjectURL(url),60000);
}
async function home() {
    if(writing)return;
    closeDialog(); forgetDraft();localStorage.removeItem(lastTaskKey);draft=last=task=null; rows=[];events=[];
    $('work').hidden=$('home').hidden=true;$('start').hidden=false;$('error').hidden=true;
    await loadHistory();
}
$('home').onclick=run(()=>draft?confirmAction('这笔还没记下','已登记的到货数量会保留。','放弃这笔并换单据',home):home());
async function init() {
    $('wechat').hidden=!/MicroMessenger/i.test(navigator.userAgent);
    if (!window.isSecureContext) throw Error('请用 HTTPS 地址打开验货助手');
    db=await new Promise((resolve,reject)=>{
        const req=indexedDB.open('daohuo-safari-v1',1);
        req.onupgradeneeded=()=>{
            req.result.createObjectStore('books');req.result.createObjectStore('events');
            req.result.createObjectStore('jobs',{keyPath:'id'});
        };
        req.onsuccess=()=>resolve(req.result);req.onerror=()=>reject(Error('无法保存任务，请用 Safari 普通窗口打开'));
    });
    await loadHistory();
    const previous=localStorage.getItem(lastTaskKey);
    if(previous && await get('jobs',previous)) await openTask(previous);
    $('file').disabled=false;
    if ('serviceWorker' in navigator) {
        navigator.serviceWorker.register('./sw.js').then(()=>navigator.serviceWorker.ready)
            .then(()=>{$('offline').textContent='此设备已可离线验货。';})
            .catch(()=>{$('offline').textContent='离线组件未就绪，请保持联网。';});
    }
}
$('file').disabled=true; run(init)();
