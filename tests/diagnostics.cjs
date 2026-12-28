const assert = require('node:assert/strict');
const launchBrowser = require('./browser.cjs');
const url = process.argv[2];
(async function () {
  const browser = await launchBrowser();
  try {
    const page = await browser.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
    const errors = [];
    const calls = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('request', r => calls.push(r.url()));
    const response = await page.goto(url);
    assert.match(response.headers()['content-security-policy'], /script-src 'nonce-/);
    assert.equal(response.headers()['cache-control'], 'no-store');
    assert.deepEqual(calls, [url]);
    for (const width of [320, 375, 390, 430, 1366]) {
      await page.setViewportSize({width,height:844});
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    }
    await page.setViewportSize({width:390,height:844});
    await page.screenshot({path:'build/diagnostics-mobile.png',fullPage:true});
    const button = page.locator('#run');
    await button.click();
    await page.getByText('局域网检测完成').waitFor();
    assert.equal(calls.filter(x => x === url + '/ping').length, 6);
    assert.equal(calls.filter(x => x === url + '/sample').length, 3);
    assert.ok(Number(await page.locator('#speed').innerText())>0);
    assert.ok(Number(await page.locator('#delay').innerText())>=1);
    assert.equal(await page.locator('progress').evaluate(p => p.value), 9);
    await page.click('#upload');
    await page.waitForFunction(()=>Number(document.querySelector('#up').textContent)>0);
    assert.equal(calls.filter(x=>x===url+'/up').length,3);
    assert.equal((await fetch(url+'/up',{method:'POST',body:'tiny'})).status,403);
    await page.route('**/up',r=>r.fulfill({status:403,body:''}));
    await page.click('#upload');
    await page.getByText('反向测试流量已用完',{exact:false}).waitFor();
    await page.unroute('**/up');
    await page.route('**/ping', r => r.abort());
    await button.click();
    await page.getByText('无法继续连接电视').waitFor();
    assert.equal(await page.locator('#speed').innerText(), '—');
    await page.unroute('**/ping');
    await button.click();
    await page.getByText('局域网检测完成').waitFor();
    await page.route('**/sample', r => r.fulfill({status:403,body:''}));
    await button.click();
    await page.getByText('本次测试流量已用完').waitFor();
    assert.ok(calls.every(x => x.startsWith(url)));
    assert.deepEqual(errors, []);
    console.log('PASS diagnostics page, local only, sizes, six timings, three downloads and three uploads, invalid sample, disconnect, retry and quota');
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode=1; });
