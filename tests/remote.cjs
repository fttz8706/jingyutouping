const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const [base,ticket] = process.argv[2].split('/#');
const send = (path,headers={})=>fetch(base+'/'+path,{method:'POST',headers});
(async()=>{
  assert.equal((await send('state')).status,401);
  assert.equal((await send('pair',{'x-ticket':ticket,origin:'http://unrelated.invalid'})).status,403);
  const browser = await chromium.launch({executablePath:process.env.CHROME,args:['--no-sandbox','--disable-dev-shm-usage']});
  try {
    const page = await browser.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
    const errors=[];
    page.on('pageerror',e=>errors.push(e.message));
    page.setDefaultTimeout(12000);
    const expect = async (selector,part)=> page.waitForFunction(([s,t])=>document.querySelector(s).textContent.includes(t),[selector,part]);
    await page.goto(process.argv[2]);
    await expect('#title','第 2 集');
    assert.equal(page.url(),base+'/');
    assert.equal((await send('pair',{'x-ticket':ticket})).status,403);
    const token=await page.evaluate(()=>sessionStorage.getItem('jingyu.library'));
    assert.ok(token && token!==ticket);
    const h={'x-session':token,'x-episode':'first'};
    assert.equal((await send('action',{...h,'x-command':'play-file'})).status,400);
    assert.equal((await send('action',{...h,'x-command':'seek:-3'})).status,400);
    await page.screenshot({path:'build/remote-mobile.png',fullPage:true});
    await page.tap('#toggle');
    await expect('#status','已暂停');
    await page.tap('[data-command=forward]');
    await expect('#current','12:49');
    await page.tap('[data-command=back]');
    await expect('#current','12:34');
    await page.focus('#seek');
    await page.keyboard.press('Home');
    await expect('#current','00:00');
    await page.tap('[data-command=audio]');
    await expect('#audio','英语');
    await page.tap('[data-command=subtitle]');
    await expect('#subtitle','关闭');
    // Lose two status requests, then recover without pairing again or replaying commands.
    let lost=0;
    await page.route('**/state',route=>{
      if(lost>=2)return route.continue();
      lost++;
      return route.abort('failed');
    });
    await page.reload();
    await expect('#status','正在重试');
    await expect('#title','第 2 集');
    assert.equal(lost,2);
    await expect('#status','已暂停');
    await expect('#subtitle','关闭');
    await expect('#audio','英语');
    await page.unroute('**/state');
    // A longer outage keeps only this tab's pairing, and no action is replayed on recovery.
    let actions=0;
    page.on('request',request=>{if(request.url()===base+'/action')actions++});
    await page.route('**/state',route=>route.abort('failed'));
    await expect('#status','正在重试');
    assert.ok(await page.locator('#controls').isHidden());
    await page.locator('#reconnect').waitFor({state:'visible',timeout:20000});
    await page.unroute('**/state');
    await page.tap('#reconnect');
    await expect('#status','已暂停');
    await expect('#current','00:00');
    assert.equal(actions,0);
    await page.route('**/state',async route=>{
      const response=await route.fetch();
      await route.fulfill({response,json:{...await response.json(),reconnecting:2}});
    },{times:1});
    await expect('#status','正在重新连接 Mac · 2/2');
    await expect('#status','已暂停');
    await page.tap('#toggle');
    await expect('#status','正在播放');
    await page.tap('#next');
    await expect('#title','<b>花絮</b>');
    assert.equal(await page.locator('#title b').count(),0);
    assert.ok(await page.locator('#next').isDisabled());
    assert.equal((await send('action',{...h,'x-command':'pause'})).status,409);
    for(const [width,height] of [[320,568],[412,840],[1280,760]]){
      await page.setViewportSize({width,height});
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
    }
    await page.tap('#quit');
    await expect('#status','已断开遥控');
    assert.equal((await send('state',h)).status,410);
    assert.deepEqual(errors,[]);
    console.log('PASS remote pairing, play/pause, skip, seek, tracks, reload, transient loss, manual reconnect, no replay, SMB status, episode isolation, revocation and layout');
  } finally {await browser.close()}
})().catch(err=>{console.error(err);process.exitCode=1});
