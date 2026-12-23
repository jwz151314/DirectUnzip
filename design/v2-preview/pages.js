const paths = {
home:'M3 10 12 3l9 7v10a1 1 0 0 1-1 1h-5v-7H9v7H4a1 1 0 0 1-1-1z',
game:'M7 6h10c3 0 4 4 5 11 0 4-3 4-6-1H8c-3 5-6 5-6 1C3 10 4 6 7 6ZM6 11h4M8 9v4m7-1h.3M18 10h.3',
film:'M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2ZM3 8h18M8 4 6 8m8-4-2 4m8-4-2 4M10 12l4 2-4 2Z',
tasks:'M10 5h11M10 12h11M10 19h11M2 5l1.5 1.5L6 3M2 12l1.5 1.5L6 10m-4 9 1.5 1.5L6 17',
settings:'M10 2h4l.6 2.6 2 .9 2.3-1.2 2 3.4-1.8 2v2.5l2 2-2 3.8-2.5-.8-2 1.2-.6 3h-4l-.6-3-2-1.2-2.5.8-2-3.8 2-2V9.7l-1.8-2 2-3.4 2.3 1.2 2-.9ZM15.5 12a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0Z',
moon:'M20.8 14a9 9 0 0 1-11-11 9 9 0 1 0 11 11ZM17 2v6m-3-3h6',
shield:'M12 2 3.5 5v6c0 5 4 9 8.5 11 4.5-2 8.5-6 8.5-11V5ZM8 12l3 3 5-6',
folder:'M2 9V6q0-2 2-2h5l2 3h8q2 0 2 2v1M2 9v9q0 2 2 2h14q1.5 0 2-2l2-8H6l-3 9',
file:'M5 3h10l5 5v13H5ZM14 3v6h6M9 12h6m-6 4h5',
zip:'M5 3h10l5 5v13H5ZM14 3v6h6M9 3v2h2v2H9v2h2v2H9v2h2v3H9v-3',
box:'m12 2 9 5v10l-9 5-9-5V7Zm0 20V12l9-5M3 7l9 5M7.5 4.5l9 5v4',
stack:'m2 7 10-5 10 5-10 5ZM2 12l10 5 10-5M2 17l10 5 10-5',
clock:'M21.5 12a9.5 9.5 0 1 1-19 0 9.5 9.5 0 1 1 19 0M12 6v6l4 2',
history:'M3 10a9 9 0 1 1 2 8M3 4v6h6M12 7v5l3 2',
down:'m6 9 6 6 6-6',next:'m9 6 6 6-6 6',arrow:'M3 12h17m-6-6 6 6-6 6',
plus:'M12 4v16M4 12h16',pause:'M8 5v14M16 5v14',play:'M6 3 21 12 6 21Z',
stop:'M6 6h12v12H6Z',close:'M6 6l12 12M6 18 18 6',min:'M5 12h14',max:'M5 5h14v14H5Z',
search:'M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0ZM15 15l6 6',
star:'M12 2l2.9 6.3 6.9 1-5 4.8L18 21l-6-3.3L6 21l1.2-6.9-5-4.8 6.9-1Z',
spark:'M12 0Q13 10 24 12 13 13 12 24 11 13 0 12 11 10 12 0',
heart:'M12 21C-8 8 6-1 12 7c6-8 20 1 0 14Z',
grid:'M3 3h7v7H3ZM14 3h7v7h-7ZM3 14h7v7H3ZM14 14h7v7h-7Z',
list:'M3 6h2m4 0h12M3 12h2m4 0h12M3 18h2m4 0h12',
disk:'m3 14 2-9h14l2 9v5H3Zm0 0h18m-4 2.5h1',
save:'M4 3h13l4 4v14H3V3Zm4 0v6h8V3M7 21v-8h10v8',
lock:'M5 10h14v11H5ZM8 10V7a4 4 0 1 1 8 0v3m-4 4v3',
eye:'M2 12q10-16 20 0-10 16-20 0ZM15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z',
tune:'M3 7h4m4 0h10M3 17h10m4 0h4M11 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0ZM17 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0Z',
check:'M4 12l5 5L20 6',sort:'M4 5h11M4 10h8M4 15h5M18 9v11m-4-4 4 4 4-4',
dots:'M5 12h.1m6.9 0h.1m6.9 0h.1',
signal:'M3 19v-3m5 3v-7m5 7V8m5 11V4',
wifi:'M2 8q10-8 20 0M5 12q7-6 14 0M9 16q3-3 6 0m-3 3v.2',
battery:'M2 6h18v12H2Zm21 4v4M5 9h10v6H5Z'
}
function icon(name,size=20,solid=false){
  return `<svg aria-hidden="true" viewBox="0 0 24 24" width="${size}" height="${size}" fill="${solid?'currentColor':'none'}" stroke="currentColor" stroke-width="${['dots','signal'].includes(name)?3.2:1.7}" stroke-linejoin="round" stroke-linecap="round"><path d="${paths[name]}"/></svg>`
}

;(function start(){
const root=document.querySelector('#app'),toast=document.querySelector('output')
const screens=['home','game','film'],labels=['首页','游戏库','视频封装','任务中心','设置']
let current=0,paused=false,selected=0,favorite=false,checked=true,timer
const games=[['海风来信','12 小时 36 分','今天','coast'],['黄昏列车','8 小时 20 分','昨天','sunset'],['萤火之森的灯','3 小时 05 分','周一','wood'],['樱色约定','6 小时 42 分','周日','pink'],['夏夜花火','1 小时 15 分','周六','fire']]
const button=(type,name,cls='',action='demo')=>`<button class="${cls}" data-act="${action}" aria-label="${name}">${type?icon(type,19,type==='play'):''}<span>${name}</span></button>`
const sym=(type,name,action='demo',cls='')=>`<button class="sym ${cls}" data-act="${action}" aria-label="${name}">${icon(type,19)}</button>`
const tiles=(type,color)=>`<i class="tile ${color}">${icon(type,23)}</i>`
const sparkle=icon('spark',15,true)
function frame(){
 const nav=[...screens,'tasks','settings'].map((i,n)=>`<a ${current===n?'aria-current="page"':''} ${n<3?`href="#${i}"`:n===4?'data-act="gallery"':'data-act="demo"'}>${icon(i,22)}<span>${labels[n]}</span>${n===3?'<b>1</b>':''}</a>`).join('')
 return `<div class="system mobile"><strong>20:36</strong>${icon('signal',16)}${icon('wifi',17)}${icon('battery',19)}</div>
 <aside><div class="brand"><img src="art/jiedu.png" alt="">解读<sup>2.0</sup></div>
 <nav>${nav}</nav>
 <div class="storage"><div class="line">${icon('disk',17)}本机存储</div><div class="meter"><i></i></div><small>剩余 186 GB / 512 GB</small></div></aside>
 <main><div class="bar"><div>${icon('min',17)}${icon('max',17)}${icon('close',17)}</div></div>
 <header><h1>${current===0?'<span class="mobile">解读</span><span class="desk">首页</span>':labels[current]}</h1>
 ${current===1?`<div class="search">${icon('search',18)}<span>搜索游戏</span></div>${button('plus','添加游戏','primary')}`:
 current===2?button('stack','批量封装','ghost'):
 `<span class="safety">${icon('shield',17)}仅在本机处理</span>${sym('moon','图片与外观','gallery','ghost')}`}</header>
 ${[home,library,video][current]()}</main>`
}
function home(){
 const items=[['zip','lilac','海风来信.zip','2.17 GB','今天  19:32'],['film','blue','夏夜花火.mp4','864 MB','昨天  22:15'],['box','peach','黄昏列车.7z','1.46 GB','昨天  18:20']]
 return `<section class="hero night"><div class="intro">
 <div class="over">${sparkle} 快速解压</div><h2><span class="desk">拖入文件，</span>开始解压</h2>
 <p>ZIP · RAR · 7z · MP4</p><div class="line">${button('folder','选择文件','primary')}${button('stack','批量解压','glass')}</div></div></section>
 <section class="task panel"><div class="line">${tiles('zip','lilac')}<div class="grow"><h4>樱色约定.zip</h4>
 <p><em>${paused?'已暂停':'正在解压'}</em> <span>·</span> 1.36 GB / 2.00 GB</p></div><strong>68<small>%</small></strong>
 ${sym(paused?'play':'pause',paused?'继续':'暂停','pause','ghost')}${sym('close','取消任务','demo','ghost')}</div>
 <div class="meter"><i></i></div><div class="line speed">${paused?'已暂停':'46.8 MB/s'} <span class="grow"></span>${paused?'等待继续':'约剩 14 秒'}</div></section>
 <div class="heading"><h3>最近使用</h3><button data-act="demo">查看全部 ${icon('next',15)}</button></div>
 <section class="panel recent">${items.map(([i,c,n,z,d])=>`<div class="line">${tiles(i,c)}<div class="grow"><h4>${n}</h4><small class="mobile">${z}　${d}</small></div><small class="desk">${z}</small><time>${d}</time>${sym('folder','打开位置','demo','desk')}${sym('dots','更多')}</div>`).join('')}</section>`
}
function library(){
 const [name,duration,date,art]=games[selected]
 const cards=games.map(([title,play,day,key],i)=>`<article class="${i===selected?'selected':''}"><button class="pick" data-act="game${i}"><div class="cover ${key}"></div><h4>${title}</h4><small>${icon('clock',14)}${play}</small></button>
 <button class="heart ${[0,3].includes(i)?'on':''}" aria-label="收藏" data-act="demo">${icon('heart',17,[0,3].includes(i))}</button></article>`).filter((_,i)=>!favorite||[0,3].includes(i)).join('')
 return `<section class="hero gamehero"><div class="backdrop ${art}"></div><div class="intro"><div class="over">${sparkle} ${selected?'已选游戏':'继续游玩'}</div><h2>${name}</h2>
 <p>${icon('clock',16)}${duration}<span class="desk">·　上次游玩　${date}</span></p>
 <div class="line">${button('play','启动游戏','primary')}${button('save','存档管理','glass')}${sym('dots','游戏详情','demo','glass')}</div></div></section>
 <div class="heading tabs"><button class="${favorite?'':'active'}" data-act="all">全部游戏 <b>5</b></button><button class="${favorite?'active':''}" data-act="fav">收藏 <b>2</b></button>
 <span class="grow"></span>${button('sort','最近游玩','sort')}${icon('down',14)}<div class="switch">${sym('grid','网格','demo','active')}${sym('list','列表')}</div></div>
 <section class="cards">${cards}</section>`
}
function video(){
 return `<div class="columns"><div class="inputs">
 <section class="panel"><div class="line heading"><h3>封装内容</h3>${button('plus','添加','minor')}</div>
 <div class="line source">${tiles('folder','peach')}<div class="grow"><h4>夏日相册</h4><small>128 个文件　·　1.26 GB</small></div>${sym('close','移除文件')}</div></section>
 <section class="panel preview"><div class="heading"><h3>封面视频</h3>${button('', '更换视频','minor')}</div>
 <div class="picture fire"><button class="play" data-act="demo" aria-label="播放预览">${icon('play',22,true)}</button>
 <div class="caption">${icon('film',17)}花火大会.mp4 <span class="grow"></span>00:18</div></div>
 <p class="desk">封装后仍可播放原视频，画面与声音保持不变。</p></section>
 </div>
 <section class="panel options"><div class="heading"><h3>输出设置</h3>${sym('tune','高级选项')}</div>
 <div class="fields">
 ${[['文件名','夏日相册.mp4','file'],['保存位置','D:\\Videos','folder'],['解压码','••••••••','eye'],['分卷大小','不分卷','down']].map(([label,value,i],index)=>`<div class="field"><span>${label}</span><button data-act="demo">${index===1?'<span class="desk">'+value+'</span><span class="mobile">内部存储 / Movies</span>':value}${icon(i,18)}</button></div>`).join('')}
 </div><button role="switch" aria-checked="${checked}" data-act="verify">封装后自动校验<i></i></button>
 <footer><div class="line">预计大小 <strong>1.28 GB</strong> <span class="grow"></span> 预计用时 <strong>约 32 秒</strong></div>
 ${button('film','开始封装','primary')}</footer></section></div>`
}
function render(){
 current=Math.max(0,screens.indexOf(location.hash.slice(1)))
 root.innerHTML=frame()
 document.title=labels[current]+' · 解读 2.0 设计预览'
}
addEventListener('hashchange',()=>{render();window.scrollTo(0,0)})
root.addEventListener('click',event=>{
 const action=event.target.closest('[data-act]')?.dataset.act
 if(!action||action==='gallery')return
 if(action==='pause')paused=!paused
 else if(action==='verify')checked=!checked
 else if(action==='all'||action==='fav')favorite=action==='fav'
 else if(action.startsWith('game'))selected=Number(action.slice(4))
 else{
  toast.hidden=false
  toast.textContent='设计预览 · 此操作仅作展示'
  clearTimeout(timer)
  timer=setTimeout(()=>toast.hidden=true,1500)
  return
 }
 render()
})
render()
})();
