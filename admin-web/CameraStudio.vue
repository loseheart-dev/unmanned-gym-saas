<script setup>
import {ref,watch,onBeforeUnmount} from 'vue'
import QRCode from 'qrcode'
import {Camera,DoorClosed,DoorOpen,Lightbulb,Users,Video} from '@lucide/vue'
import {studioCall} from './api'

const props=defineProps({stores:Array})
const store=ref(''),gates=ref([]),gate=ref(''),qr=ref(''),state=ref(),error=ref(''),warning=ref('')
const lock=ref(null),pin=ref(''),sending=ref(false),resultMessage=ref('')
async function control(event){
 if(sending.value||!gate.value)return
 sending.value=true
 const version=epoch
 const input={event}
 if(event==='PIN'){input.code='67#'+pin.value;pin.value=''}
 try{
  await studioCall(store.value,'devices/'+gate.value,input)
  if(version!==epoch)return
  resultMessage.value=event==='PIN'?'密码已验证，正在确认入场':'已发送，等待设备回执'
  log(resultMessage.value)
 }catch(e){if(version===epoch)resultMessage.value=event==='PIN'?'密码无效、已使用或不在预约时段':e.message}
 finally{sending.value=false}
}
const cameras=ref([]),cameraId=ref('')
const live=ref(),running=ref(false),starting=ref(false),person=ref(null),recording=ref(false)
const clips=ref([]),replay=ref(''),history=ref([]),code=ref(''),enrolled=ref(false),consent=ref(false)
const message=ref(''),checking=ref(false),ready=ref(false)
let disposed=false,epoch=0,cycle=0,pollTimer,stream,engine,recorder,expire,template,sample,observed=0,frameTime
function log(text){
 history.value=[{text,time:new Date().toLocaleTimeString('zh-CN',{hour12:false})},...history.value].slice(0,12)
}
watch(()=>props.stores,rows=>{if(!rows.some(s=>s.id===store.value))store.value=rows[0]?.id||''},{immediate:true})
watch(store,async id=>{
 reset()
 gate.value=''
 gates.value=[]
 if(!id)return
 try{
   const rows=await studioCall(id,'gates')
   if(store.value!==id||disposed)return
   gates.value=rows
   gate.value=rows[0]?.id||''
   if(!rows.length)error.value='请先配置在线、执行成功且支持远程开门的模拟入口'
 }catch(e){if(id===store.value)error.value=e.message+' · 请确认后端已开启门禁演示'}
},{immediate:true})
watch(gate,async id=>{
 if(!id)return
 reset()
 const version=epoch
 const row=gates.value.find(g=>g.id===id)
 const image=await QRCode.toDataURL(row.scanCode,{width:260,margin:3})
 if(version!==epoch)return
 qr.value=image
 refresh(version)
})
async function refresh(version){
 if(version!==epoch||disposed)return
 try{
   const detected=!document.hidden&&running.value&&Date.now()-observed<3500?person.value:null
   const result=await studioCall(store.value,'observe',{gateId:gate.value,person:detected})
   if(version!==epoch)return
   const prev=state.value?.status,next=result.status
   if(next.opened&&!prev?.opened){
     log('门锁已开启')
     message.value=''
   }
   if(prev&&next.lit!==prev.lit)log(next.lit?'灯光已开启':'灯光已关闭')
   if(prev&&next.alarms>prev.alarms)log(next.occupants?'检测到人员活动':'空场人形告警 · 请复核')
   state.value=result
   if(result.protocol){
     const snapshot=await studioCall(store.value,'devices/'+gate.value)
     if(version!==epoch)return
     if(lock.value&&lock.value.online!==snapshot.online)log(snapshot.online?'门锁恢复在线':'门锁已离线')
     if(lock.value&&lock.value.battery!==snapshot.battery&&snapshot.battery!=null)log('门锁电量 '+snapshot.battery+'%')
     lock.value=snapshot
     if(resultMessage.value.startsWith('已发送'))resultMessage.value=''
   }
   error.value=''
 }catch(e){if(version===epoch){error.value=e.message;state.value=null}}
 finally{if(version===epoch&&!disposed)pollTimer=setTimeout(()=>refresh(version),1400)}
}
async function start(){
 const current=++cycle
 starting.value=true
 warning.value=''
 try{
   if(!navigator.mediaDevices?.getUserMedia)throw Error('请使用 HTTPS 或 localhost 开启摄像头')
   const media=await navigator.mediaDevices.getUserMedia({video:{width:{ideal:640},height:{ideal:480},...(cameraId.value?{deviceId:{exact:cameraId.value}}:{facingMode:'user'})},audio:false})
   if(current!==cycle){media.getTracks().forEach(t=>t.stop());return}
   stream=media
   cameras.value=(await navigator.mediaDevices.enumerateDevices()).filter(d=>d.kind==='videoinput')
   if(current!==cycle)return
   cameraId.value=media.getVideoTracks()[0].getSettings().deviceId||''
   stream.getVideoTracks()[0].onended=stop
   live.value.srcObject=media
   await live.value.play()
   const detector=await (await import('./vision')).createVision()
   if(current!==cycle)return
   engine=detector
   running.value=true
   log('本机摄像头已连接')
   detect(current)
 }catch(e){
   if(current===cycle){stop();warning.value=e.name==='NotAllowedError'?'未获得摄像头权限，仍可扫码开门':e.message}
 }finally{if(current===cycle)starting.value=false}
}
async function detect(current){
 if(current!==cycle||disposed)return
 try{
   const video=live.value
   if(video.readyState>=2&&video.currentTime!==frameTime&&!document.hidden){
     frameTime=video.currentTime
     const face=consent.value
     const result=await engine.detect(video,face)
     if(current!==cycle){result.sample?.fill(0);return}
     sample?.fill(0)
     if(!consent.value)result.sample?.fill(0)
     observed=Date.now()
     person.value=result.person
     sample=face&&consent.value?result.sample:null
     ready.value=!!sample
   }else{person.value=null;sample?.fill(0);sample=null;ready.value=false}
 }catch(e){if(current===cycle){warning.value='检测已停止 · '+e.message;stop()}return}
 setTimeout(()=>detect(current),480)
}
function forget(){
 clearTimeout(expire)
 template?.fill(0);sample?.fill(0)
 template=null;sample=null;ready.value=false;enrolled.value=false;consent.value=false;code.value='';message.value=''
}
function toggleConsent(){
 if(!consent.value){forget();return}
 message.value=''
 expire=setTimeout(()=>{forget();message.value='本次录入已清除'},180000)
}
function enroll(){
 if(!consent.value||!sample||Date.now()-observed>2000){message.value='请单人正对镜头，稍后重试';return}
 template=sample
 sample=null
 ready.value=false
 enrolled.value=true
 message.value='已录入，请再次正对镜头验证'
}
async function verify(){
 if(!consent.value||!sample||Date.now()-observed>2000||!engine.matches(template,sample)){
   message.value='未匹配，请单人正对镜头重试';return
 }
 const version=epoch
 checking.value=true
 try{
   await studioCall(store.value,'match',{gateId:gate.value,code:code.value})
   if(version!==epoch)return
   forget()
   message.value='比对通过，等待预约校验'
   log(message.value)
 }catch(e){if(version===epoch)message.value=e.message+'，请重新配对'}
 finally{checking.value=false}
}
function record(){
 if(recording.value){recorder.stop();recording.value=false;return}
 const version=epoch,chunks=[],start=new Date()
 try{
   const clip=new MediaRecorder(stream,{videoBitsPerSecond:900000})
   recorder=clip
   clip.ondataavailable=e=>{if(e.data.size)chunks.push(e.data)}
   clip.onstop=()=>{
     clearTimeout(limit)
     if(disposed||version!==epoch||!chunks.length)return
     const url=URL.createObjectURL(new Blob(chunks,{type:clip.mimeType}))
     clips.value.unshift({url,time:start.toLocaleTimeString()+' – '+new Date().toLocaleTimeString()})
     if(clips.value.length>5)removeClip(clips.value.at(-1).url)
   }
   clip.start(1000)
   const limit=setTimeout(()=>{if(clip.state==='recording'){clip.stop();recording.value=false}},180000)
   recording.value=true
 }catch{warning.value='当前浏览器无法录像'}
}
function removeClip(url){
 if(replay.value===url)replay.value=''
 clips.value=clips.value.filter(c=>c.url!==url)
 URL.revokeObjectURL(url)
}
function stop(){
 ++cycle
 if(recording.value&&recorder?.state==='recording')recorder.stop()
 recording.value=false
 stream?.getTracks().forEach(track=>track.stop())
 if(live.value)live.value.srcObject=null
 stream=null;person.value=null;observed=0;starting.value=false;running.value=false
 forget()
}
function reset(){
 ++epoch
 clearTimeout(pollTimer)
 stop()
 clips.value.forEach(c=>removeClip(c.url))
 lock.value=null;pin.value='';resultMessage.value='';state.value=null;qr.value='';history.value=[];error.value='';warning.value=''
}
onBeforeUnmount(()=>{disposed=true;reset()})
</script>
<template>
<section class="studio">
 <div class="tools">
  <select v-model="store" aria-label="门店"><option v-for="s in stores" :key="s.id" :value="s.id">{{s.name}}</option></select>
  <select v-if="gate" v-model="gate" aria-label="入口"><option v-for="g in gates" :key="g.id" :value="g.id">{{g.name}}</option></select>
  <span>模拟设备</span>
 </div>
 <p v-if="error" role="alert">{{error}}</p>
 <div v-if="gate" class="grid">
  <div class="monitor">
   <div class="screen">
    <video ref="live" muted playsinline autoplay></video>
    <Camera v-if="!running&&!starting" :size="42"/>
    <span>{{starting?'正在载入本地模型':!running?'摄像头未开启':person===null?'检测暂停':person?'检测到人形':'现场监测中'}}</span>
   </div>
   <div class="tools">
    <select v-if="cameras.length>1" v-model="cameraId" :disabled="starting" aria-label="摄像头" @change="stop();start()">
     <option v-for="(c,i) in cameras" :key="c.deviceId" :value="c.deviceId">{{c.label||'摄像头 '+(i+1)}}</option>
    </select>
    <button v-if="!running&&!starting" class="solid" @click="start">开启摄像头</button>
    <button v-else @click="stop">关闭摄像头</button>
    <button v-if="running" @click="record"><Video :size="15"/>{{recording?'停止录像':'本机录像'}}</button>
   </div>
   <p v-if="warning" role="alert">{{warning}}</p>
   <div v-if="running" class="face">
    <label v-if="!enrolled"><input type="checkbox" v-model="consent" @change="toggleConsent"> 我同意本次本机人脸比对，特征最多保存 3 分钟</label>
    <div class="tools" v-if="consent">
     <input aria-label="配对码" v-model="code" :disabled="enrolled" maxlength="8" inputmode="numeric" placeholder="小程序 8 位配对码">
     <button v-if="!enrolled" :disabled="!ready||!/^\d{8}$/.test(code)" @click="enroll">录入人脸</button>
     <template v-else><button class="solid" :disabled="checking||!ready" @click="verify">刷脸入场</button><button @click="forget">清除人脸</button></template>
    </div>
    <p role="status">{{message||(consent&&!ready?'请单人正对镜头，正在提取特征':'')}}</p>
   </div>
   <template v-if="clips.length">
    <h3>本机回放 · 离开页面后清除</h3>
    <div class="tools" v-for="clip in clips" :key="clip.url"><button @click="replay=clip.url">{{clip.time}}</button><button @click="removeClip(clip.url)">删除录像</button></div>
    <video v-if="replay" controls :src="replay" playsinline></video>
   </template>
  </div>
  <div class="entry">
   <img v-if="qr" :src="qr" alt="小程序预约入口二维码">
   <strong>小程序扫码入场</strong>
   <a v-if="qr" :href="qr" download="MONO-入口码.png">保存入口码</a>
   <template v-if="state">
    <div class="indicators">
     <span :class="{on:state.status.opened}"><component :is="state.status.opened?DoorOpen:DoorClosed"/>{{state.status.opened?'已开门':'已锁定'}}</span>
     <span :class="{on:state.status.lit}"><Lightbulb/>{{state.status.lit?'灯亮':'灯灭'}}</span>
     <span><Users/>{{state.status.occupants}} 人在场</span>
    </div>
    <p v-if="!state.camera">请配置在线的模拟摄像机以记录告警</p>
    <p v-if="!state.status.automatic">请启用自动灯控并配置模拟灯具</p>
    <p v-if="state.remaining!=null">{{state.remaining}} 秒后关灯</p>
    <h3>近一小时人形告警 · {{state.status.alarms}}</h3>
   </template>
   <template v-if="lock">
    <h3>模拟门锁 · {{lock.online?'在线':'离线'}}{{lock.battery==null?'':' · 电量 '+lock.battery+'%'}}</h3>
    <template v-if="lock.lock">
     <div class="tools"><span>已下发 {{lock.active}} / 5</span><span>待下发 {{lock.waiting}}</span><span>已回收 {{lock.revoked}}</span></div>
     <form class="tools" @submit.prevent="control('PIN')">
      <label>67# <input v-model="pin" type="password" aria-label="临时密码" placeholder="6 位临时密码" maxlength="6" inputmode="numeric" autocomplete="off"></label>
      <button :disabled="sending||!lock.online||!/^[0-9]{6}$/.test(pin)">密码入场</button>
     </form>
    </template>
    <div class="tools">
     <button :disabled="sending" @click="control(lock.online?'OFFLINE':'ONLINE')">{{lock.online?'模拟离线':'恢复上线'}}</button>
     <button :disabled="sending" @click="control('LOW_BATTERY')">低电量</button>
     <button :disabled="sending" @click="control('HUMAN_ALARM')">人形告警</button>
     <button :disabled="sending" @click="control('DOOR_LEFT_OPEN')">门未关</button>
     <button v-if="lock.failed" :disabled="sending" @click="control('RETRY')">重试失败消息</button>
    </div>
    <p role="status" v-if="resultMessage">{{resultMessage}}</p>
   </template>
   <div class="event" v-for="(row,i) in history" :key="i"><time>{{row.time}}</time>{{row.text}}</div>
  </div>
 </div>
</section>
</template>
<style scoped>
.studio{max-width:1120px;margin:22px auto;color:#e9eaef;font-size:14px}
.tools,.event,.indicators,.indicators span,button{display:flex;align-items:center;gap:10px}
.tools{flex-wrap:wrap;margin:12px 0}
.tools>span,time,label{color:#b3b3bb;font-size:13px}
button,select,input:not([type=checkbox]){border:1px solid #38383c;background:#202023;border-radius:8px;padding:10px 14px;font:inherit;color:inherit}
input:not([type=checkbox]){max-width:185px}
button{cursor:pointer}
button:disabled{opacity:.42;cursor:default}
button.solid{background:#fe764a;color:#141415}
.grid{display:grid;grid-template-columns:minmax(0,1.65fr) minmax(290px,1fr);gap:20px}
.monitor,.entry{padding:20px;background:#171719;border:1px solid #29292d;border-radius:16px}
.screen{aspect-ratio:4/3;background:#101916;border-radius:10px;position:relative;overflow:hidden;display:grid;place-items:center;color:#aab8b4}
.screen video{position:absolute;transform:scaleX(-1)}
video{width:100%;display:block}
.screen span{position:absolute;top:14px;left:14px;background:#0009;padding:7px 10px;border-radius:6px;color:white}
.entry{text-align:center}
.entry img{border-radius:12px;display:block;width:65%;max-width:242px;margin:0 auto 18px}
strong{font-size:17px}
.entry a{display:block;color:#aaaab3;font-size:13px;margin-top:8px}
.indicators{margin:24px 0;justify-content:space-around}
.indicators span{flex-direction:column;background:#242427;padding:14px 6px;flex:1;border-radius:10px;white-space:nowrap;font-size:13px}
.indicators .on{background:#193a2e;color:#86e6b6}
h3,.event{text-align:left;font-size:14px;border-top:1px solid #303036;padding:13px 0;margin:0}
[role=alert]{color:#ff9e81}
@media(max-width:950px){.grid{grid-template-columns:1fr}}
</style>
