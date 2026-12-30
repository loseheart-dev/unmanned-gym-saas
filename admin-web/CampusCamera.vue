<script setup>
import {ref,onBeforeUnmount} from 'vue'
import {Maximize,Minimize,Play,Square,VideoOff} from '@lucide/vue'
import {desk} from './api'

const canvas=ref(),panel=ref(),wide=ref(false),active=ref(false),playing=ref(false)
const status=ref('未连接'),hint=ref('')
let current,timeout,retry
function stop(message='已停止'){
 clearTimeout(timeout)
 clearTimeout(retry)
 current?.abort()
 current=null
 active.value=playing.value=false
 status.value=message
 canvas.value?.getContext('2d').clearRect(0,0,1280,720)
 hint.value=''
}
function reconnect(control,reason){
 if(control!==current)return
 stop('连接中断')
 active.value=true
 hint.value=reason+' · 5 秒后重试'
 retry=setTimeout(start,5000)
}
async function start(){
 stop('正在连接')
 active.value=true
 const control=current=new AbortController()
 let ticket
 try{ticket=await desk('campus-camera/ticket')}catch{
  if(current===control)stop('无法获取播放权限，请重新登录')
  return
 }
 if(current!==control)return
 const arm=ms=>{
  clearTimeout(timeout)
  timeout=setTimeout(()=>reconnect(control,'未收到画面，请检查摄像头网络和本地密码'),ms)
 }
 try{
  arm(25000)
  const response=await fetch('http://127.0.0.1:18766/live',{
   signal:control.signal,headers:{'X-Mono-Ticket':ticket},credentials:'omit',cache:'no-store',redirect:'error',referrerPolicy:'no-referrer'
  })
  if(current!==control)return
  if(response.status===403)return stop('配对失败，请核对蓝海密钥和电脑时间')
  if(response.status===429)return reconnect(control,'请关闭其他预览窗口')
  if(!response.ok||!response.body)throw Error()
  const reader=response.body.getReader()
  const ctx=canvas.value.getContext('2d'),decoder=new TextDecoder()
  // Multipart boundaries and JPEG payloads can both span multiple network reads.
  const buffer=new Uint8Array(2*1024*1024)
  let used=0
  while(current===control){
   const {value,done}=await reader.read()
   if(done||control.signal.aborted)break
   buffer.set(value,used)
   used+=value.length
   while(used){
    const header=decoder.decode(buffer.subarray(0,Math.min(used,256)))
    const begin=header.indexOf('\r\n\r\n')+4
    if(begin<4)break
    const size=Number(/Content-length:\s*(\d+)/i.exec(header)?.[1])
    if(!size||begin+size>buffer.length)throw Error()
    if(used<begin+size)break
    const jpeg=new Blob([buffer.subarray(begin,begin+size)],{type:'image/jpeg'})
    buffer.copyWithin(0,begin+size,used)
    used-=begin+size
    const frame=await createImageBitmap(jpeg)
    if(current!==control){frame.close();return}
    ctx.drawImage(frame,0,0,1280,720)
    frame.close()
    playing.value=true
    status.value='实时'
    arm(8000)
   }
  }
  reconnect(control,'摄像头已断开，请检查 IP 和本地密码')
 }catch{
  reconnect(control,'请启动 Mac 答辩监控并允许浏览器访问本地网络')
 }
}
async function expand(){
 if(document.fullscreenElement)return document.exitFullscreen()
 if(wide.value){wide.value=false;return}
 try{await panel.value.requestFullscreen()}catch{wide.value=true}
}
function sync(){wide.value=!!document.fullscreenElement}
function escape(e){if(e.key==='Escape')wide.value=false}
function close(){stop()}
document.addEventListener('fullscreenchange',sync)
window.addEventListener('keydown',escape)
window.addEventListener('pagehide',close)
onBeforeUnmount(()=>{
 stop()
 document.removeEventListener('fullscreenchange',sync)
 window.removeEventListener('keydown',escape)
 window.removeEventListener('pagehide',close)
})
</script>
<template>
<section ref="panel" class="campus" :class="{wide}">
 <div class="display">
  <canvas ref="canvas" width="1280" height="720" aria-label="萤石 C6c 实时画面"/>
  <div v-if="!playing" class="empty"><VideoOff :size="32" :stroke-width="1.4"/>
   <span v-if="hint">{{hint}}</span>
   <button v-if="!active" class="start" @click="start"><Play :size="16"/>开始预览</button>
  </div>
  <span class="state" :class="{playing}" role="status">{{status}}</span>
 </div>
 <div class="controls">
  <strong>萤石 C6c</strong>
  <span v-if="playing">720p</span>
  <button v-if="active" @click="stop()"><Square :size="15"/>停止预览</button>
  <button @click="expand"><component :is="wide?Minimize:Maximize" :size="16"/>{{wide?'退出全屏':'全屏'}}</button>
 </div>
</section>
</template>
<style scoped>
.campus{max-width:min(1280px,calc((100dvh - 248px)*16/9));min-width:min(100%,460px);margin:22px auto}
.display{position:relative;background:#08090a;aspect-ratio:16/9;border-radius:14px;overflow:hidden;color:white}
canvas{display:block;width:100%;height:100%}
.empty,.state,.controls,button{display:flex;align-items:center;gap:9px}
.empty{position:absolute;inset:0;justify-content:center;flex-direction:column;color:#bbb;gap:18px;text-align:center;padding:20px}
.state{position:absolute;top:14px;left:14px;background:#111c;padding:6px 11px;border-radius:8px}
.state:before{content:'';height:7px;width:7px;background:#999;border-radius:50%}
.playing:before{background:#64e797}
.controls{padding:14px 0;gap:16px}
.controls strong{font-size:16px;margin-right:auto}
.controls span{color:var(--ink-2)}
button{border-radius:9px;padding:10px 13px;border:1px solid var(--hair-2)}
button:hover{background:var(--paper-3)}
.start,.start:hover{background:var(--signal);color:#160d08;font-weight:600}
.wide,.campus:fullscreen{position:fixed;inset:0;z-index:4000;display:grid;place-items:center;background:#000;margin:0;max-width:none;width:100%;height:100%}
.wide .display{width:min(100vw,177.77dvh);border-radius:0}
.wide .controls{position:absolute;bottom:10px;right:12px;background:var(--paper);border-radius:10px;padding:6px}
.wide .controls strong,.wide .controls span{display:none}
</style>
