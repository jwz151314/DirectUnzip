// Run with Node 22+ and local Chrome. No package installation required.
import {spawn} from 'node:child_process'
import {mkdirSync,writeFileSync} from 'node:fs'
import {join} from 'node:path'
import {fileURLToPath} from 'node:url'
import assert from 'node:assert/strict'
const base = new URL('../design/v2-preview/',import.meta.url)
const profile=fileURLToPath(new URL('../../.cache/preview-browser/',base))
const browser=spawn(process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe',
 ['--headless=new','--no-first-run','--disable-background-networking','--disable-sync','--disable-gpu',
 '--hide-scrollbars','--no-default-browser-check','--remote-debugging-port=0','--user-data-dir='+profile,'about:blank'],
 {windowsHide:true,stdio:['ignore','ignore','pipe']})
const timer=setTimeout(()=>{browser.kill();throw Error('Browser timeout')},60000)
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
 await run(`Promise.all(['coast','covers','night','jiedu'].map(name=>{const img=new Image();img.src='art/'+name+'.png';return img.decode()}))`)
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
