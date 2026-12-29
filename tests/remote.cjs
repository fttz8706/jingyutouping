const assert = require('node:assert/strict');
const launchBrowser = require('./browser.cjs');
const [base,ticket] = process.argv[2].split('/#');
const send = (path,headers={})=>fetch(base+'/'+path,{method:'POST',headers});
(async()=>{
  assert.equal((await send('state')).status,401);
  assert.equal((await send('queue')).status,401);
  assert.equal((await fetch(base+'/queue')).status,400);
  assert.equal((await send('pair',{'x-ticket':ticket,origin:'http://unrelated.invalid'})).status,403);
  const browser = await launchBrowser();
  try {
    const page = await browser.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true});
    // Keep guide images consistent. Full-page capture also stalls touch input on headless WPE.
    const capture = async name=>{
      if(browser.browserType().name()==='chromium')
        await page.screenshot({path:'build/'+name+'.png',fullPage:true});
    };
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
    for(const cmd of ['pick:0','pick:-1','pick:01','pick:3','pick:Share/movie.mp4'])
      assert.equal((await send('action',{...h,'x-command':cmd})).status,400);
    assert.equal((await send('queue',{'x-session':token})).status,409);
    assert.ok(!(await (await send('state',h)).text()).includes('家庭录像'));
    await expect('#count','1 / 3');
    assert.equal(await page.locator('#list button').count(),0);
    assert.equal((await send('action',{...h,'x-command':'play-file'})).status,400);
    assert.equal((await send('action',{...h,'x-command':'seek:-3'})).status,400);
    await capture('remote-mobile');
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
    for(const [cmd,selector,msg] of [['speed','#speed','1.25×'],['stopAfter','#stopState','开'],
        ['keepPlaying','#stopState','关'],['repeat','#range','A 00:00'],['earlier','#offset','提前'],
        ['resetOffset','#offset','同步'],['later','#offset','延后']]){
      await page.tap('[data-command='+cmd+']');
      await expect(selector,msg);
    }
    await page.focus('#seek');
    await page.keyboard.press('End');
    await expect('#remaining','8 秒');
    await expect('#status','本集已看完');
    await expect('#upNext','旅行 & 花絮');
    assert.ok(await page.isHidden('#transport'));
    await capture('remote-next');
    // A skipped outro has the same countdown controls without claiming a natural finish.
    await page.route('**/state',async route=>{
      const response=await route.fetch();
      await route.fulfill({response,json:{...await response.json(),skippedCredits:true}});
    });
    await expect('#status','已跳过片尾');
    assert.ok(await page.isHidden('#transport'));
    await page.unroute('**/state');
    await page.tap('[data-command=finish]');
    await page.waitForSelector('#transport');
    await expect('#current','00:00');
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
    // A delayed list must not reopen on a later episode.
    let resume,ready;
    const hold = new Promise(resolve=>{resume=resolve});
    const loaded = new Promise((resolve,reject)=>{
      const limit=setTimeout(()=>reject(Error('Queue request did not arrive')),12000);
      ready=()=>{clearTimeout(limit);resolve()};
    });
    await page.route('**/queue',async route=>{
      const response=await route.fetch();
      ready();await hold;await route.fulfill({response});
    },{times:1});
    try{
      await Promise.all([page.tap('#pick'),loaded]);
      await page.tap('#next');
      await expect('#title','<b>花絮</b>');
    }finally{resume()}
    await page.unrouteAll({behavior:'wait'});
    assert.equal(await page.locator('#title b').count(),0);
    assert.ok(await page.locator('#playlist').isHidden());
    assert.equal((await send('queue',h)).status,409);
    assert.equal((await send('action',{...h,'x-command':'pause'})).status,409);
    await page.tap('#pick');
    await expect('#list','家庭录像');
    assert.equal(await page.locator('#list [aria-current]').textContent(),'旅行 & 花絮.mp4');
    assert.ok(await page.locator('#list [aria-current]').isDisabled());
    await page.tap('#list button[data-number="3"]');
    await expect('#title','家庭录像');
    await expect('#current','01:30');
    assert.ok(await page.locator('#next').isDisabled());
    assert.ok(await page.locator('#playlist').isHidden());
    await page.tap('#pick');
    await expect('#list','家庭录像');
    await capture('queue-mobile');
    for(const [width,height] of [[320,568],[412,840],[1280,760]]){
      await page.setViewportSize({width,height});
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
    }
    await page.route('**/state',async route=>{
      const response=await route.fetch();
      await route.fulfill({response,json:{...await response.json(),episode:'solo',queueSize:0,queueIndex:-1}});
    });
    await page.locator('#picker').waitFor({state:'hidden'});
    assert.equal(await page.locator('#list button').count(),0);
    assert.ok(await page.locator('#toggle').isVisible());
    await page.tap('#quit');
    await expect('#status','已断开遥控');
    assert.equal(await page.locator('#list button').count(),0);
    const revoked=await Promise.all([send('queue',h),send('state',h)]);
    assert.deepEqual(revoked.map(r=>r.status),[410,410]);
    assert.deepEqual(errors,[]);
    console.log('PASS remote pairing, play/pause, skip, seek, speed, subtitle offset, sleep, repeat, countdown cancel, tracks, reload, transient loss, manual reconnect, no replay, SMB status, queue selection, delayed response, episode isolation, revocation and layout');
  } finally {await browser.close()}
})().catch(err=>{console.error(err);process.exitCode=1});
