// Run with Node 22+ and local Chrome. No package installation required.
import {spawn} from 'node:child_process'
import {mkdirSync,writeFileSync} from 'node:fs'
import {join} from 'node:path'
import {fileURLToPath} from 'node:url'
import assert from 'node:assert/strict'
const base = new URL('../design/v2-preview/',import.meta.url)
const profile=fileURLToPath(new URL('../../.cache/preview-browser/',base))
const browser=spawn(process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe',
 ['--headless=new','--incognito','--no-first-run','--disable-background-networking','--disable-sync','--disable-gpu',
 '--hide-scrollbars','--no-default-browser-check','--remote-debugging-port=0','--user-data-dir='+profile,'about:blank'],
 {windowsHide:true,stdio:['ignore','ignore','pipe']})
const timer=setTimeout(()=>{browser.kill();throw Error('Browser timeout')},275000)
let ws
try {
 const port=await new Promise((resolve,reject)=>{
   browser.on('error',reject)
   browser.stderr.on('data',buf=>{const match=String(buf).match(/DevTools listening on ws:\/\/127\.0\.0\.1:(\d+)/); if(match)resolve(match[1])})
 })
 const targets=await (await fetch('http://127.0.0.1:'+port+'/json/list')).json()
 ws=new WebSocket(targets.find(t=>t.type==='page').webSocketDebuggerUrl)
 await new Promise(resolve=>ws.onopen=resolve)
 const pending=new Map()
 let seq=0
 ws.onmessage=e=>{
   const {id,error,result}=JSON.parse(e.data)
   if(!pending.has(id))return
   const {resolve,reject}=pending.get(id)
   pending.delete(id)
   if(error)reject(Error(error.message))
   else resolve(result)
 }
 function send(method,params={}){
   return new Promise((resolve,reject)=>{
     const id=++seq
     pending.set(id,{resolve,reject})
     ws.send(JSON.stringify({id,method,params}))
   })
 }
 async function run(expression){
   const data=await send('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true})
   assert(!data.exceptionDetails,JSON.stringify(data.exceptionDetails))
   return data.result.value
 }
 await send('Page.enable')
 await send('Page.navigate',{url:new URL('index.html',base).href})
 for(let i=0;i<80;i++){
   await new Promise(resolve=>setTimeout(resolve,50))
   if(await run("!!document.querySelector('main')"))break
 }
 assert(await run("!!document.querySelector('main')"),'Preview failed to initialize')
 await run(`Promise.all(['jiedu.png',...sources.slice(0,7).map(s=>s.id+'.jpg')].map(name=>{const img=new Image();img.src='art/'+name;return img.decode()}))`)
 const pages=['home','game','film']
 const out=fileURLToPath(new URL('shots/',base))
 if(process.argv.includes('--render'))mkdirSync(out,{recursive:true})
 for(const [width,height,scale,os] of [[1360,868,1,'windows'],[412,915,2,'android'],[360,780,1],[320,690,1],[1024,768,1]]){
   await send('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor:scale,mobile:width<900})
   for(const [i,page] of pages.entries()){
     await run(`document.querySelectorAll('nav a')[${i}].click()`)
     await run('new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve(true))))')
     const status=await run(`({
       page:document.querySelector('nav [aria-current]').hash,
       overflow:document.documentElement.scrollWidth-innerWidth,
       clipped:Array.from(document.querySelectorAll('button,h4,nav a')).filter(e=>e.clientWidth&&e.scrollWidth>e.clientWidth+1).map(e=>e.innerText),
       bottom:Math.round(document.querySelector('main').lastElementChild.getBoundingClientRect().bottom),
       fold:innerHeight-(innerWidth<901?81:0)
     })`)
     console.log(width,page,JSON.stringify(status))
     assert.equal(status.page,'#'+page)
     assert.equal(status.overflow,0)
     assert.deepEqual(status.clipped,[])
     if(os && !(os==='android'&&page==='game'))assert(status.bottom<=status.fold,'Content below fold')
     if(os && process.argv.includes('--render')){
       const shot=await send('Page.captureScreenshot',{format:'png',fromSurface:true})
       writeFileSync(join(out,os+'-'+page+'.png'),Buffer.from(shot.data,'base64'))
     }
     const test=['pause','fav','verify'][i]
     assert(await run(`(()=>{const action=()=>document.querySelector('[data-act="${test}"]').click(); const before=document.querySelector('main').innerHTML; action(); const changed=before!==document.querySelector('main').innerHTML; action(); return changed})()`))
     if(i===1)await run("document.querySelector('[data-act=all]').click()")
   }
 }
 async function until(condition,attempts=180){
   for(let i=0;i<attempts;i++){
     if(await run(condition))return
     await new Promise(resolve=>setTimeout(resolve,100))
   }
   throw Error('Timed out waiting for '+condition+' / '+await run("document.querySelector('#gallery output')?.textContent"))
 }
 await until("document.querySelector('#online')?.disabled===false")
 assert(await run("online.ariaChecked==='false' && !performance.getEntriesByType('resource').some(r=>r.name.startsWith('https:'))"))
 assert(await run("sources.length===14 && new Set(sources.map(s=>s.id)).size===14 && sources.every(s=>new URL(s.url).origin==='https://thumb.wikimedia.org')"))
 await run(`document.querySelector('nav [data-act="gallery"]').click()`)
 assert(await run("gallery.open && gallery.scrollWidth===gallery.clientWidth"))
 await run(`window.calls=[]; window.liveFetch=window.fetch
   window.mock=async (url,opts)=>{
      calls.push([url,opts.credentials,opts.referrerPolicy])
      const canvas=document.createElement('canvas')
      canvas.width=100;canvas.height=60
      return new Response(await new Promise(done=>canvas.toBlob(done,'image/jpeg')))
   }
   window.fetch=mock
   window.prop=key=>document.documentElement.style.getPropertyValue('--image-'+key)
   window.choosePhoto=async()=>{
     const input=gallery.querySelector('input'), transfer=new DataTransfer()
     const image=await new Promise(done=>document.createElement('canvas').toBlob(done))
     transfer.items.add(new File([image],'local-only.png',{type:'image/png'}))
     input.files=transfer.files
     await input.onchange()
   }
   choosePhoto()`)
 assert(await run("prop('night').includes('blob:')"))
 await run("window.fixed=prop('night'); online.click()")
 await until("gallery.querySelector('output').textContent==='今天的图片已就绪'")
 assert(await run(`calls.length===6 && calls.every(([url,c,r])=>sources.some(s=>s.url===url)&&c==='omit'&&r==='no-referrer') && prop('night')===fixed && prop('video').includes('blob:')`))
 await run("window.dispatchEvent(new Event('online'))")
 assert.equal(await run("calls.length"),6)
 await run(`window.before=prop('video')
   const OldDate=Date
   window.Date=class extends OldDate {constructor(...a){super(...(a.length?a:[OldDate.now()+86400000]))} static now(){return OldDate.now()+86400000}}
   window.dispatchEvent(new Event('online'))`)
 await until("calls.length===12 && prop('video')!==before")
 assert(await run("calls[0][0]!==calls[6][0] && prop('night')===fixed"))
 await run("window.Date=OldDate;window.fetch=async()=>{throw Error('offline')}; before=prop('video');window.dispatchEvent(new Event('online'))")
 await until("gallery.querySelector('output').textContent.includes('图源暂不可用')")
 assert(await run("prop('video')===before && prop('night')===fixed"))
 await run("online.onclick()")
 assert(await run("!prop('video').includes('blob:')&&prop('night')===fixed"))
 await run("document.querySelector('#reset').onclick()")
 assert(await run("!prop('night').includes('blob:')"))
 // A transient network error should retry only that image.
 await run(`window.retryCount=0; window.fetch=(...args)=>{
   if(++retryCount===1)throw new TypeError('temporary connection failure')
   return mock(...args)
 }; online.click()`)
 await until("gallery.querySelector('output').textContent==='今天的图片已就绪'")
 assert.equal(await run('retryCount'),8)
 await run('online.onclick()')
 if(process.argv.includes('--live')){
   // Clear only the synthetic images in this isolated incognito test session.
   await run("new Promise((resolve,reject)=>{const r=indexedDB.open('directunzip-v2-photos');r.onsuccess=()=>{const tx=r.result.transaction('images','readwrite');tx.objectStore('images').clear();tx.oncomplete=()=>{r.result.close();resolve(true)};tx.onabort=reject}})")
   await send('Page.reload')
   await until("document.querySelector('#online')?.disabled===false && !window.prop")
   await run("window.liveFetch=window.fetch;window.prop=key=>document.documentElement.style.getPropertyValue('--image-'+key);gallery.showModal()")
   await run("window.fetch=liveFetch; online.click()")
   await until("!gallery.querySelector('output').textContent.includes('正在更新')",2400)
   assert.equal(await run("gallery.querySelector('output').textContent"),'今天的图片已就绪')
   assert(await run("slots.every(key=>prop(key).includes('blob:'))"))
   await send('Page.reload')
   await until("document.querySelector('#online')?.disabled===false && !window.prop")
   assert(await run("online.ariaChecked==='true' && slots.every(k=>document.documentElement.style.getPropertyValue('--image-'+k).includes('blob:'))"))
   assert(await run("!performance.getEntriesByType('resource').some(r=>r.name.startsWith('https:'))"))
   await run("online.onclick()")
   console.log('Live gallery verified')
 }
 await run("gallery.close()")
 console.log('Daily rotation, privacy, offline fallback and custom photo priority passed')
 if(process.argv.includes('--render')){
   await send('Emulation.setDeviceMetricsOverride',{width:1821,height:920,deviceScaleFactor:1,mobile:false})
   await send('Page.navigate',{url:new URL('compare.html',base).href})
   for(let i=0;i<60;i++){
     await new Promise(resolve=>setTimeout(resolve,50))
     if(await run("document.images.length===6 && [...document.images].every(img=>img.naturalWidth)"))break
   }
   assert(await run("document.images.length===6 && [...document.images].every(img=>img.naturalWidth)"))
   for(const page of pages){
     const clip=await run(`(()=>{const {x,y,width,height}=document.getElementById('${page}').getBoundingClientRect();return {x,y,width,height,scale:1}})()`)
     const shot=await send('Page.captureScreenshot',{format:'jpeg',quality:96,captureBeyondViewport:true,clip})
     writeFileSync(join(out,'compare-'+page+'.jpg'),Buffer.from(shot.data,'base64'))
   }
 }
 console.log('Preview checks passed')
} finally {
 clearTimeout(timer)
 ws?.close()
 browser.kill()
}
