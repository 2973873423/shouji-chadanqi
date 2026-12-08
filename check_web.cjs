// node check_web.cjs [single.xls combined.xlsx] [--webkit]
const fs=require('node:fs'), path=require('node:path'), os=require('node:os'), http=require('node:http'), assert=require('node:assert/strict');
let pw;
try {pw=require('playwright');} catch {pw=require(path.join(process.env.USERPROFILE,'.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright'));}
const root=path.join(__dirname,'web'), scratch=fs.mkdtempSync(path.join(os.tmpdir(),'daohuo-check-'));
const inputs=process.argv.slice(2).filter(arg=>arg!=='--webkit');
const [single,combined]=inputs.length ? inputs : require('./check-fixtures.cjs')(scratch);
const mime={'.html':'text/html','.css':'text/css','.js':'text/javascript','.png':'image/png','.webmanifest':'application/manifest+json'};
let disconnected=false;
const server=http.createServer((req,res)=>{
    if(disconnected){req.socket.destroy();return;}
    const url=new URL(req.url,'http://localhost');
    const relative=url.pathname.slice('/daohuo/'.length)||'index.html';
    if(!url.pathname.startsWith('/daohuo/')||relative.includes('..')){res.writeHead(404).end();return;}
    const file=path.join(root,relative);
    if(!fs.existsSync(file)){res.writeHead(404).end();return;}
    res.setHeader('Content-Type',mime[path.extname(file)]||'text/plain');fs.createReadStream(file).pipe(res);
});
function makeCameraFile(code){
    const left=['0001101','0011001','0010011','0111101','0100011','0110001','0101111','0111011','0110111','0001011'];
    const parity=['LLLLLL','LLGLGG','LLGGLG','LLGGGL','LGLLGG','LGGLLG','LGGGLL','LGLGLG','LGLGGL','LGGLGL'][+code[0]];
    const invert=s=>[...s].map(b=>b==='0'?'1':'0').join('');
    let bars='101';
    for(let i=1;i<=6;i++)bars+=parity[i-1]==='L'?left[+code[i]]:[...invert(left[+code[i]])].reverse().join('');
    bars+='01010';for(let i=7;i<13;i++)bars+=invert(left[+code[i]]);
    bars+='101';
    const w=640,h=480,y=Buffer.alloc(w*h,235);
    for(let i=0;i<bars.length;i++)if(bars[i]==='1')for(let row=120;row<360;row++)y.fill(16,row*w+130+i*4,row*w+134+i*4);
    const frame=Buffer.concat([Buffer.from('FRAME\n'),y,Buffer.alloc(w*h/2,128)]);
    const filename=path.join(scratch,'camera.y4m');
    fs.writeFileSync(filename,Buffer.concat([Buffer.from('YUV4MPEG2 W640 H480 F5:1 Ip A1:1 C420jpeg\n'),frame,frame]));
    return filename;
}
(async()=>{
    assert.ok(single&&combined,'Pass the two original sample workbook paths');
    await new Promise(r=>server.listen(0,'127.0.0.1',r));
    const webkit=process.argv.includes('--webkit');
    const browser=webkit ? pw.webkit : pw.chromium, errors=[];
    const options={acceptDownloads:true,viewport:{width:390,height:844}};
    if (!webkit) Object.assign(options,{channel:'chrome',args:['--use-fake-ui-for-media-stream','--use-fake-device-for-media-stream','--use-file-for-fake-video-capture='+makeCameraFile('6953706407526')]});
    let context,page;
    async function launch(){
        context=await browser.launchPersistentContext(path.join(scratch,'profile'),options);
        page=context.pages()[0] || await context.newPage();page.on('pageerror',e=>errors.push(e.message));page.setDefaultTimeout(12000);
    }
    const attachment=file=>typeof file==='string' ? {name:path.basename(file),mimeType:'application/octet-stream',buffer:fs.readFileSync(file)} : file;
    await launch();
    try {
        const url='http://127.0.0.1:'+server.address().port+'/daohuo/';
        await page.goto(url);
        const btn=name=>page.getByRole('button',{name,exact:true});
        const manual=async code=>{await btn('手输条码或编号').click();await page.getByRole('textbox',{name:'条码或商品编号'}).fill(code);await btn('查单').click();};
        const load=async(file,lines)=>{
            await page.locator('#file').waitFor();await page.locator('#file').setInputFiles(attachment(file));
            await Promise.race([page.getByText(lines).waitFor({timeout:65000}),
                page.locator('#error').waitFor({timeout:65000}).then(async()=>{throw Error(await page.locator('#error').innerText());})]);
            await btn('开始验货').click();await btn('扫描商品条码').waitFor();
        };
        await load(single,'25 行商品 · 1 张单据');
        if (webkit) await manual('6953706407526'); else await btn('扫描商品条码').click();
        await page.locator('#quantity').waitFor({timeout:20000});
        assert.match(await page.locator('#result').innerText(),/零售价/);
        await page.locator('#quantity').fill('3');await btn('查看详情').click();
        assert.match(await page.locator('#body').innerText(),/6953706407526/);await btn('关闭').click();
        await btn('记下这笔').click();await btn('确认数量，记下').click();await btn('撤销本次').waitFor();
        assert.match(await page.locator('#result').innerText(),/多到 2/);
        await btn('撤销本次').click();await page.getByText('本次已撤销').waitFor();
        await manual('unlisted-123');await page.locator('#quantity').fill('2');await btn('先记数量，稍后核对').click();
        await btn('核对这笔').click();await btn('确认是单外商品').click();await page.getByText('已列为单外商品').waitFor();
        await btn('核对到货清单').click();const download=page.waitForEvent('download');await btn('导出验货结果').click();
        assert.match(fs.readFileSync(await (await download).path(),'utf8'),/"unlisted-123".*"单外"/);
        await btn('换单据').click();await load(combined,'1256 行商品 · 9 张单据');
        await manual('6975609591713');const options=page.locator('#body .entry');assert.equal(await options.count(),2);
        assert.match(await options.allTextContents().then(x=>x.join()),/¥270/);
        await options.first().click();await btn('记下这笔').click();await btn('撤销本次').waitFor();
        await manual('还没记下的条码');await page.locator('#quantity').fill('7');
        await context.close();await launch();await page.goto(url);
        await page.locator('#quantity').waitFor();assert.equal(await page.locator('#quantity').inputValue(),'7');
        assert.match(await page.locator('#result').innerText(),/还没记下的条码/);
        await btn('先记数量，稍后核对').click();await btn('核对这笔').waitFor();
        await page.evaluate(()=>navigator.serviceWorker.ready);await page.waitForFunction(()=>!!navigator.serviceWorker.controller);
        disconnected=true;await page.reload();
        await btn('最近登记').click();assert.equal(await page.locator('#body .entry').count(),2);
        assert.match(await page.locator('#body').innerText(),/本次数量 1/);assert.match(await page.locator('#body').innerText(),/本次数量 7/);await btn('关闭').click();
        await btn('换单据').click();await page.locator('#file').setInputFiles(attachment(combined));await page.getByText('1256 行商品 · 9 张单据').waitFor();
        const checks=page.locator('#scopes input');for(let i=1;i<9;i++)await checks.nth(i).uncheck();
        await btn('开始验货').click();await btn('最近登记').click();await page.getByText('还没有登记记录').waitFor();
        await btn('关闭').click();await btn('换单据').click();
        const xlsx=require('./web/vendor/xlsx.full.min.js'),book=xlsx.utils.book_new();
        xlsx.utils.book_append_sheet(book,xlsx.utils.aoa_to_sheet([['商品名称','条码','数量'],['离线验货','0010',6]]),'清单');
        await load({name:'离线.xlsx',mimeType:'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',buffer:Buffer.from(xlsx.write(book,{type:'array',bookType:'xlsx'}))},'1 行商品 · 1 张单据');
        await manual('0010');assert.match(await page.locator('#result').innerText(),/离线验货/);
        await btn('取消这笔').click();await btn('换单据').click();
        const related=await page.evaluate(async()=> {
            const jobs=await get('jobs');
            return jobs.filter(j=>jobs.some(other=>other.id!==j.id && other.hash===j.hash));
        });
        assert.equal(related.length,2);
        const remove=job=>page.getByRole('button',{name:'删除单据 '+job.name+' '+job.label,exact:true});
        await remove(related[0]).click();await btn('关闭').click();
        assert.ok(await page.evaluate(id=>get('jobs',id),related[0].id));
        const stale=await context.newPage();await stale.goto(url);
        await stale.waitForFunction(()=>!!db);await stale.evaluate(id=>openTask(id),related[0].id);
        await remove(related[0]).click();await btn('确认删除').click();
        await remove(related[0]).waitFor({state:'detached'});
        assert.equal(await page.evaluate(id=>get('events',id),related[0].id),undefined);
        assert.ok(await page.evaluate(hash=>get('books',hash),related[0].hash));
        const conflict=await stale.evaluate(async()=>{
            try {await save([...events,{id:crypto.randomUUID(),row:null,code:'stale',qty:1,time:Date.now()}]);return '';}
            catch(e){return e.message;}
        });
        assert.match(conflict,/另一窗口/);await stale.close();
        await remove(related[1]).click();await btn('确认删除').click();
        await remove(related[1]).waitFor({state:'detached'});
        assert.equal(await page.evaluate(hash=>get('books',hash),related[1].hash),undefined);
        await page.reload();await load(combined,'1256 行商品 · 9 张单据');
        await btn('最近登记').click();await page.getByText('还没有登记记录').waitFor();
        assert.deepEqual(errors,[]);
        console.log('PASS:',webkit?'WebKit manual lookup':'Chrome video EAN-13','+ two workbooks, overage, undo, outside item, CSV, duplicate candidates, browser relaunch with pending quantity, offline reload/new import, isolated document scopes.');
    }finally {await context.close();}
})().catch(e=>{console.error(e);process.exitCode=1;}).finally(()=>{server.close();fs.rmSync(scratch,{recursive:true,force:true});});
