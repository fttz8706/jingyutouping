const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const launchBrowser = require('./browser.cjs');
const url = process.argv[2];
const [base,code] = url.split('/#');
const sample = readFileSync('docs/JingyuCast-Sync.mp4');
const video = {name:'旅行 <山海> 01.MP4',mimeType:'video/mp4',buffer:sample};
(async () => {
  const foreign = await fetch(base+'/pair',{method:'POST',headers:{
    origin:'http://unrelated.invalid','x-client':'a'.repeat(32),'x-code':code
  }});
  assert.equal(foreign.status,403);
  const browser = await launchBrowser();
  try {
    const desktop = await browser.newPage({viewport:{width:1366,height:800}});
    await desktop.goto(base);
    await desktop.fill('#code','000000');
    await desktop.click('#connect');
    await desktop.getByText(/配对码不正确/).waitFor();
    if (process.env.CLIP_MANUAL_FILE) {
      await desktop.fill('#code',code);
      await desktop.click('#connect');
      await desktop.waitForSelector('#pick');
      await desktop.setInputFiles('#file',process.env.CLIP_MANUAL_FILE);
      await desktop.click('#send');
      await desktop.getByText('视频已送达电视').waitFor();
      assert.equal(await desktop.locator('#percent').textContent(),'100%');
      console.log('PASS desktop pairing after an incorrect code and local file transfer');
      return;
    }
    const page = await browser.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
    const errors = [], requests = [];
    page.on('pageerror',e=>errors.push(e.message));
    page.on('request',r=>requests.push(r.url()));
    const response = await page.goto(url);
    assert.match(response.headers()['content-security-policy'], /script-src 'nonce-/);
    await page.waitForSelector('#pick');
    assert.equal(page.url(),base+'/');
    await desktop.fill('#code',code);
    await desktop.click('#connect');
    await desktop.getByText(/已有设备连接/).waitFor();
    await desktop.close();
    for (const width of [320,375,390,430,1366]) {
      await page.setViewportSize({width,height:844});
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
    }
    await page.setViewportSize({width:390,height:844});
    await page.screenshot({path:'build/clip-mobile.png',fullPage:true});
    assert.equal(await page.locator('#file').evaluate(input=>input.multiple),false);
    // Force a known duration even on headless WebKit hosts without MP4 codecs.
    const before=requests.length;
    await page.evaluate(()=>{window.originalLength=window.readLength;window.readLength=async()=>600.1});
    await page.setInputFiles('#file',{...video,name:'too-long.mp4',buffer:Buffer.from('duration-only')});
    await page.getByText(/视频超过 10 分钟/).waitFor();
    assert.equal(requests.slice(before).filter(u=>u.endsWith('/begin')).length,0);
    await page.evaluate(()=>{window.readLength=window.originalLength;delete window.originalLength});
    await page.setInputFiles('#file',{...video,name:'test.mp4',buffer:Buffer.from('invalid video')});
    await page.click('#send');
    await page.getByText(/没有识别到/).waitFor();
    const choose = async () => {
      await page.setInputFiles('#file', video);
      assert.equal(await page.locator('#fileName').textContent(),video.name);
      await page.click('#send');
    };
    // Cancel a committed chunk while its response is delayed. Deliver it after cancellation.
    await page.evaluate(() => {
      const original = window.fetch.bind(window);
      window.fetch = async (path,options) => {
        if (path !== '/chunk') return original(path,options);
        const response = await original(path,options);
        const copy = new Response(await response.text());
        window.fetch = original;
        return new Promise(resolve => { window.ack = () => resolve(copy); });
      };
    });
    await choose();
    await page.waitForFunction(()=>typeof window.ack==='function');
    await page.click('#cancel');
    await page.getByText('已取消发送。').waitFor();
    await page.evaluate(()=>window.ack());
    assert.ok(await page.locator('#pick').isVisible());
    // Drop all responses to force a pause. Clearing after reload must not append to stale bytes.
    await page.route('**/chunk', r=>r.abort());
    await choose();
    await page.getByText('发送已暂停').waitFor();
    await page.reload();
    await page.getByText('上次传输尚未完成').waitFor();
    await page.click('#cancel');
    await page.getByText('已取消发送。').waitFor();
    await page.unroute('**/chunk');
    // Keep the actual browser upload path. A Playwright route.fetch() replay can lose
    // WebKit's file-backed Blob. Throw only after the server committed the first block.
    await page.evaluate(() => {
      window.offsets = [];
      const original = window.fetch.bind(window);
      window.restore = () => { window.fetch = original; };
      window.fetch = async (path,options) => {
        if (path !== '/chunk') return original(path,options);
        offsets.push(Number(options.headers['x-offset']));
        if (offsets.length === 1) {
          const response = await original(path,options);
          window.commitStatus = response.status;
          await response.text();
        }
        throw new TypeError('connection lost');
      };
    });
    await choose();
    await page.getByText('发送已暂停').waitFor();
    assert.equal(await page.evaluate(()=>window.commitStatus),200);
    assert.ok(await page.locator('progress').evaluate(p=>p.value>0 && p.value<100));
    const offsets = await page.evaluate(()=>window.offsets);
    assert.equal(offsets.filter(n=>n===0).length,1);
    await page.evaluate(()=>{
      window.restore();
      const original = window.fetch.bind(window);
      window.finishes = 0;
      window.fetch = async (path,options) => {
        const response = await original(path,options);
        if (path !== '/finish') return response;
        window.finishes++;
        await response.text();
        throw new TypeError('completion acknowledgement lost');
      };
    });
    await page.click('#send');
    await page.getByText('视频已送达电视').waitFor();
    assert.equal(await page.evaluate(()=>window.finishes),1);
    assert.equal(await page.locator('#percent').textContent(),'100%');
    assert.ok(requests.every(u=>u.startsWith(base+'/')||u.startsWith('blob:'+base+'/')));
    assert.deepEqual(errors,[]);
    console.log('PASS clip pairing, single sender, layouts, malformed file, reload, in-flight cancel, lost chunk and completion acknowledgements, pause and resume');
  } finally { await browser.close(); }
})().catch(error=>{ console.error(error); process.exitCode=1; });
