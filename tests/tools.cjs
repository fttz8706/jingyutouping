const assert=require('node:assert/strict');
const launchBrowser=require('./browser.cjs');
const [gate,report]=process.argv.slice(2);

(async()=>{
  const browser=await launchBrowser();
  try{
    const phone=await browser.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
    const requests=[],errors=[];
    phone.on('request',req=>requests.push(req.url()));
    phone.on('pageerror',err=>errors.push(err.message));
    const fits=async(name)=>{
      if(browser.browserType().name()==='chromium')
        await phone.screenshot({path:'build/'+name+'.png',fullPage:true});
      for(const width of [320,375,414,1024]){
        await phone.setViewportSize({width,height:640});
        assert.ok(await phone.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
      }
      await phone.setViewportSize({width:390,height:844});
    };
    await phone.goto(gate);
    const origin=new URL(gate).origin;
    assert.equal(phone.url(),origin+'/');
    assert.deepEqual(await phone.locator('button').evaluateAll(b=>b.map(x=>x.value)),['PHOTO','CLIP','CHECK','LINK']);
    await fits('tools-choose');
    await phone.click('button[value=LINK]');
    await phone.waitForSelector('#url');
    assert.notEqual(new URL(phone.url()).origin,origin);
    assert.equal(new URL(phone.url()).hash,'');
    await fits('tools-link');
    await phone.fill('#url','http://localhost/private.mp4');
    await phone.click('#submit');
    await phone.waitForFunction(()=>document.getElementById('status').textContent.includes('请填写'));
    await phone.fill('#url','https://example.com/a.mp4');
    await phone.click('#submit');
    await phone.waitForFunction(()=>document.getElementById('status').textContent.includes('已送达'));
    assert.ok(await phone.isHidden('#url'));
    assert.equal(await phone.inputValue('#url'),'');
    assert.ok(await phone.isHidden('#submit'));
    assert.equal((await fetch(origin+'/')).status,410);
    await phone.goto(report);
    await phone.waitForSelector('#copy');
    assert.equal(new URL(phone.url()).hash,'');
    assert.equal(await phone.innerText('#result'),'短片 · 声音输出\n检查电视声音输出。');
    await fits('tools-report');
    await phone.click('#copy');
    await phone.waitForFunction(()=>document.getElementById('copy').textContent.startsWith('已'));
    await phone.goto(report);
    await phone.reload();
    await phone.waitForFunction(()=>document.getElementById('result').textContent.includes('已失效'));
    assert.ok(await phone.isHidden('#copy'));
    assert.deepEqual(errors,[]);
    assert.ok(requests.every(url=>new URL(url).hostname==='127.0.0.1'));
    console.log('PASS one-task selection, handover, local validation, one-time report, copy, layouts and no external requests');
  }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
