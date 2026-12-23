// Each index is a distinct artwork slot. The selected game's banner shares its cover.
const slots = ['night','coast','sunset','wood','pink','fire','video']
const sources = [
  {
    "id": 179962435,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/6d/Tokyo_Tower%2C_Minato_City.jpg/1280px-Tokyo_Tower%2C_Minato_City.jpg"
  },
  {
    "id": 11007588,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/e/e2/Imagoura_Kasumi_Coast04bs4440.jpg/1280px-Imagoura_Kasumi_Coast04bs4440.jpg"
  },
  {
    "id": 28889862,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/81/205kei_train_in_JR_Nikko_line_02.JPG/1280px-205kei_train_in_JR_Nikko_line_02.JPG"
  },
  {
    "id": 53593907,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/83/Kiyomizu-dera%2C_Kyoto%2C_November_2016_-01.jpg/1280px-Kiyomizu-dera%2C_Kyoto%2C_November_2016_-01.jpg"
  },
  {
    "id": 164228977,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/66/Mount_Fuji_at_sunset%2C_March_2025.jpg/1280px-Mount_Fuji_at_sunset%2C_March_2025.jpg"
  },
  {
    "id": 31256362,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/0/06/Shirakawago.jpg/1280px-Shirakawago.jpg"
  },
  {
    "id": 3750540,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/b9/2007_Nagaoka_Festival_004_Edit.jpg/1280px-2007_Nagaoka_Festival_004_Edit.jpg"
  },
  {
    "id": 7525469,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/54/Night_view_of_Rokk%C5%8D_Island_and_Higashinada-ku%2C_Kobe%2C_Japan.jpg/1280px-Night_view_of_Rokk%C5%8D_Island_and_Higashinada-ku%2C_Kobe%2C_Japan.jpg"
  },
  {
    "id": 53627077,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/65/Himeji_Castle%2C_November_2016_-02.jpg/1280px-Himeji_Castle%2C_November_2016_-02.jpg"
  },
  {
    "id": 154935643,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a2/View_towards_Mount_Fuji_from_Arakurayama_Sengen_Park_in_Fujiyoshida%2C_Yamanashi%2C_Japan%2C_2024_May_-_2.jpg/1280px-View_towards_Mount_Fuji_from_Arakurayama_Sengen_Park_in_Fujiyoshida%2C_Yamanashi%2C_Japan%2C_2024_May_-_2.jpg"
  },
  {
    "id": 53850360,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5d/Ninomaru_Palace%2C_November_2016.jpg/1280px-Ninomaru_Palace%2C_November_2016.jpg"
  },
  {
    "id": 17942998,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/f3/Rokko_Tenrandai_Night_View.jpg/1280px-Rokko_Tenrandai_Night_View.jpg"
  },
  {
    "id": 53649743,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/1c/Kobe_Port_Tower_and_Maritime_Museum%2C_November_2016.jpg/1280px-Kobe_Port_Tower_and_Maritime_Museum%2C_November_2016.jpg"
  },
  {
    "id": 46443045,
    "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/98/Naha_Okinawa_Japan_Shuri-Castle-02.jpg/1280px-Naha_Okinawa_Japan_Shuri-Castle-02.jpg"
  }
]

function setupGallery(){
const dialog=document.querySelector('#gallery')
const state=dialog.querySelector('output')
const enable=dialog.querySelector('#online')
const picker=dialog.querySelector('select')
const file=dialog.querySelector('input')
const remove=dialog.querySelector('#reset')
const credit=dialog.querySelector('#credit')
const labels=['首页','海风来信','黄昏列车','萤火之森的灯','樱色约定','夏夜花火','视频预览']
const current=new Map(),custom=new Map(),daily=new Map()
let controller, busy=false, lastAttempt=0
function day(){
 const d=new Date()
 return Date.UTC(d.getFullYear(),d.getMonth(),d.getDate())/86400000
}
const db=new Promise(resolve=>{
 const open=indexedDB.open('directunzip-v2-photos',1)
 open.onupgradeneeded=()=>open.result.createObjectStore('images')
 open.onsuccess=()=>resolve(open.result)
 open.onerror=open.onblocked=()=>resolve(null)
}).catch(()=>null)
async function put(name,value){
 const store=await db
 if(!store)return false
 return new Promise(resolve=>{
  const tx=store.transaction('images','readwrite')
  tx.objectStore('images').put(value,name)
  tx.oncomplete=()=>resolve(true)
  tx.onabort=()=>resolve(false)
 }).catch(()=>false)
}
async function get(name){
 const store=await db
 if(!store)return
 return new Promise(resolve=>{
  const item=store.transaction('images').objectStore('images').get(name)
  item.onsuccess=()=>resolve(item.result)
  item.onerror=()=>resolve()
 }).catch(()=>undefined)
}
function selection(){
 const key=picker.value
 remove.disabled= !custom.has(key)
 credit.hidden=custom.has(key)
 credit.href='credits.html#p'+current.get(key).id
}
function paint(key){
 const active=custom.get(key)||(enable.ariaChecked==='true' && daily.get(key))
 const old=current.get(key)
 if(active && old===active)return
 const seed=sources[slots.indexOf(key)]
 const next=active || {id:seed.id,url:'art/'+seed.id+'.jpg'}
 current.set(key,next)
 document.documentElement.style.setProperty('--image-'+key,'url("'+next.url+'")')
 if(picker.value===key)selection()
}
async function decode(blob){
 if(!blob||blob.size>5*1024*1024||!['image/jpeg','image/png','image/webp'].includes(blob.type))throw Error('格式或大小不支持')
 const url=URL.createObjectURL(blob)
 const img=new Image()
 img.src=url
 try{
  await img.decode()
  if(img.naturalWidth*img.naturalHeight>24000000)throw Error('图片尺寸过大')
  return url
 }catch(e){URL.revokeObjectURL(url);throw e}
}
async function fetchPhoto(source,signal){
 try{
  return await requestPhoto(source,signal)
 }catch(error){
  // One retry for transient transport failures. Respect HTTP errors and offline mode.
  if(signal.aborted || !navigator.onLine || !['TypeError','AbortError'].includes(error.name))throw error
  await new Promise(resolve=>setTimeout(resolve,1200))
  if(signal.aborted)throw error
  return requestPhoto(source,signal)
 }
}
async function requestPhoto(source,signal){
 const abort=new AbortController()
 const cancel=()=>abort.abort()
 signal.addEventListener('abort',cancel)
 const timer=setTimeout(cancel,15000)
 try{
  const result=await fetch(source.url,{credentials:'omit',redirect:'error',referrerPolicy:'no-referrer',signal:abort.signal})
  if(!result.ok || !result.headers.get('content-type')?.startsWith('image/jpeg') ||
    Number(result.headers.get('content-length'))>5242880)throw Error('图源暂不可用')
  const reader=result.body.getReader()
  let size=0
  const chunks=[]
  while(true){
   const {done,value}=await reader.read()
   if(done)break
   size+=value.length
   if(size>5242880){await reader.cancel();throw Error('超过下载上限')}
   chunks.push(value)
  }
  return new Blob(chunks,{type:'image/jpeg'})
 } finally{clearTimeout(timer);signal.removeEventListener('abort',cancel)}
}
function updateLabel(){
 const on=enable.ariaChecked==='true'
 const label=document.querySelector('.safety')
 if(label)label.lastChild.textContent=on?'每日换图已开启':'仅在本机处理'
}
async function refresh(force=false){
 if(enable.ariaChecked!=='true'||busy)return
 const today=day()
 const required=slots.filter(key=>!custom.has(key)&&daily.get(key)?.day!==today)
 if(!required.length){state.textContent='今天的图片已就绪';return}
 if(!force && Date.now()-lastAttempt<3600000)return
 busy=true
 lastAttempt=Date.now()
 controller=new AbortController()
 const {signal}=controller
 let failed=false, saved=true, consecutive=0
 state.textContent='正在更新今日图片…'
 try{
  for(const key of required){
   if(signal.aborted)return
   if(custom.has(key))continue
   const source=sources[(today+slots.indexOf(key))%sources.length]
   try{
    const blob=await fetchPhoto(source,signal)
    const url=await decode(blob)
    if(signal.aborted || custom.has(key)){URL.revokeObjectURL(url);continue}
    const old=daily.get(key)
    const item={day:today,id:source.id,blob}
    daily.set(key,{...item,url})
    paint(key)
    if(old)URL.revokeObjectURL(old.url)
    consecutive=0
    if(!await put('daily-'+key,item))saved=false
   }catch{
    failed=true
    if(signal.aborted || ++consecutive===2)break
   }
  }
  if(!signal.aborted)state.textContent=failed?'图源暂不可用，保留已有图片，稍后重试。':saved?'今天的图片已就绪':'已更新，浏览器未能保存缓存。'
 } finally{
  busy=false
  if(signal.aborted&&enable.ariaChecked==='true')refresh(true)
 }
}
function toggle(on){
 enable.ariaChecked=String(on)
 updateLabel()
 if(!on){
  controller?.abort()
  state.textContent='仅使用本地图片'
 }
 slots.forEach(paint)
 if(on) refresh(true)
}
async function init(){
 slots.forEach((key,i)=>picker.add(new Option(labels[i],key)))
 const online=await get('allow')
 await Promise.all(slots.map(async key=>{
  for(const [prefix,map] of [['custom',custom],['daily',daily]]){
   const item=await get(prefix+'-'+key)
   if(item && (map===custom || sources.some(s=>s.id===item.id))){
    try{map.set(key,{...item,url:await decode(item.blob)})}catch{}
   }
  }
 }))
 toggle(online===true)
 selection()
 enable.disabled=false
 file.disabled=false
}
picker.onchange=selection
enable.onclick=async()=>{
 const on=enable.ariaChecked!=='true'
 toggle(on)
 if(!await put('allow',on))state.textContent='此浏览器无法保存开关，本次选择仅在当前页面生效。'
}
file.onchange=async()=>{
 const key=picker.value,blob=file.files[0]
 if(!blob)return
 file.value=''
 try{
  const url=await decode(blob)
  const old=custom.get(key)
  custom.set(key,{url})
  paint(key)
  if(old)URL.revokeObjectURL(old.url)
  state.textContent=await put('custom-'+key,{blob})?'已固定此图片，不参与轮换。':'已固定，仅本次预览有效。'
 }catch{state.textContent='请选用 5 MB 以内的 JPG、PNG 或 WebP 图片。'}
}
remove.onclick=async()=>{
 const key=picker.value
 const old=custom.get(key)
 custom.delete(key)
 paint(key)
 if(old)URL.revokeObjectURL(old.url)
 state.textContent=await put('custom-'+key,null)?'已恢复默认图片':'仅本次预览恢复默认图片。'
 refresh(true)
}
document.querySelector('#app').addEventListener('click',e=>{
 if(e.target.closest('[data-act="gallery"]'))dialog.showModal()
})
new MutationObserver(updateLabel).observe(document.getElementById('app'),{childList:true})
document.addEventListener('visibilitychange',()=>{if(!document.hidden)refresh()})
window.addEventListener('online',()=>refresh(true))
setInterval(()=>{if(!document.hidden)refresh()},60000)
init()
}
setupGallery()
