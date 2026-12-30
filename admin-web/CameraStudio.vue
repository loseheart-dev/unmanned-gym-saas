<script setup>
import {ref,computed,watch,onBeforeUnmount} from 'vue'
import LockTerminal from './LockTerminal.vue'
import QuickTests from './QuickTests.vue'
import {ElMessageBox} from 'element-plus'
import QRCode from 'qrcode'
import {Camera,DoorClosed,DoorOpen,Lightbulb,Users,Video,Play} from '@lucide/vue'
import {studioCall} from './api'
import {passAction,passReceipt} from './studioPass.js'
import {useStudioCamera} from './useStudioCamera'

const props=defineProps({stores:Array,tab:String})
const store=ref(''),gates=ref([]),gate=ref(''),qr=ref(''),state=ref(),error=ref('')
const lock=ref(null),terminal=ref(false),sending=ref(false),resultMessage=ref('')
// The loopback preview belongs to this Mac, independent of store video and recording.
const localDemo=location.origin==='http://127.0.0.1:34674'
const showLocal=ref(false),previewFrame=ref(null)
function sizePreview(event){
 if(event.origin==='http://127.0.0.1:18765'&&previewFrame.value&&event.source===previewFrame.value.contentWindow){
  previewFrame.value.classList.toggle('wide',event.data?.monoPreviewWide===true)
 }
}
if(localDemo)window.addEventListener('message',sizePreview)
onBeforeUnmount(()=>window.removeEventListener('message',sizePreview))
watch([store,gate,()=>props.tab],()=>{showLocal.value=false})
const viewing=computed(()=>props.tab==='studio/camera')
const {live,running,starting,person,warning,uploadError,previewError,cameras,cameraId,remote,
 replay,selected,clips,play,next,start,stop,observation}=useStudioCamera(store,viewing)
watch(selected,value=>{if(value)showLocal.value=false})
const labels={OPEN:'扫码开门',ENTRY:'密码入场',LIGHT_ON:'开灯',LIGHT_OFF:'关灯',ONLINE:'上线',OFFLINE:'离线',LOW_BATTERY:'低电量',DOOR_LEFT_OPEN:'门未关',HUMAN_ALARM:'人形告警'}
const results={PENDING:'等待回执',RUNNING:'执行中',UNKNOWN:'待核实',SUCCEEDED:'成功',FAILED:'失败',SUPERSEDED:'已替代',PROCESSED:'',IGNORED:'已忽略'}
const clock=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'})
const time=value=>clock.format(new Date(value))
const status=computed(()=>state.value?.status)
const online=computed(()=>lock.value?.online??(gates.value.find(g=>g.id===gate.value)?.onlineStatus==='ONLINE'))
let epoch=0,timer,pendingPass
function reset(){
 ++epoch
 pendingPass=null
 clearTimeout(timer)
 lock.value=null;terminal.value=false;resultMessage.value='';state.value=null;qr.value='';error.value=''
}
watch(()=>props.stores,rows=>{if(!rows.some(s=>s.id===store.value))store.value=rows[0]?.id||''},{immediate:true})
watch(store,async id=>{
 gate.value=''
 gates.value=[]
 reset()
 if(!id)return
 const version=epoch
 try{
  const rows=await studioCall(id,'gates')
  if(version!==epoch)return
  gates.value=rows
  gate.value=rows[0]?.id||''
  if(!rows.length)error.value='该门店没有可用的模拟入口'
 }catch(e){if(version===epoch)error.value=e.message}
},{immediate:true})
watch(gate,async id=>{
 if(!id)return
 reset()
 const version=epoch
 const row=gates.value.find(g=>g.id===id)
 const image=await QRCode.toDataURL(row.scanCode,{width:900,margin:4,errorCorrectionLevel:'M'})
 if(version!==epoch)return
 qr.value=image
 refresh(version)
})
async function refresh(version){
 if(version!==epoch)return
 try{
  const result=await studioCall(store.value,'observe',{gateId:gate.value,person:observation()})
  if(version!==epoch)return
  state.value=result
  if(result.protocol){
   const snapshot=await studioCall(store.value,'devices/'+gate.value)
   if(version!==epoch)return
   lock.value=snapshot
   const receipt=passReceipt(snapshot.passes,pendingPass)
   if(receipt){resultMessage.value=receipt;pendingPass=null}
  }
  error.value=''
 }catch(e){if(version===epoch){error.value=e.message;state.value=null;lock.value=null}}
 finally{if(version===epoch)timer=setTimeout(()=>refresh(version),1100)}
}
async function control(event){
 if(sending.value||!gate.value)return
 sending.value=true
 resultMessage.value=''
 const version=epoch
 const input={event}
 try{
  if(event==='LIGHT')await studioCall(store.value,'light',{gateId:gate.value,on:!status.value.lit})
  else await studioCall(store.value,'devices/'+gate.value,input)
  if(version!==epoch)return
  resultMessage.value=event==='LIGHT'?'灯控已执行':'已发送，等待设备回执'
  setTimeout(()=>{if(version===epoch)resultMessage.value=''},3000)
 }catch(e){if(version===epoch)resultMessage.value=e.message}
 finally{sending.value=false}
}
const passes={QUEUED:'待下发',ISSUED:'下发中',ACTIVE:'已下发',REMOVING:'撤销中',REVOKED:'已撤销'}
const gateName=computed(()=>[props.stores.find(s=>s.id===store.value)?.name,gates.value.find(g=>g.id===gate.value)?.name].join(' · '))
watch(()=>props.tab,()=>terminal.value=false)
async function changePass(pass){
 const version=epoch,action=passAction(pass)
 if(sending.value||!action)return
 const issue=action==='reissue'
 sending.value=true
 try{
  const message=issue?'将为订单 '+pass.orderNo+' 重新下发此门锁的通行权限。门锁确认后生效，旧密码保持失效。':
   '订单 '+pass.orderNo+' 将无法再使用此门锁扫码或输入密码入场。预约仍然保留，不会自动退款。'
  await ElMessageBox.confirm(message,issue?'重新下发通行权限？':'撤销通行权限？',
   {confirmButtonText:issue?'确认下发':'确认撤销',cancelButtonText:'取消',type:'warning'})
  if(version!==epoch)return
  if(!lock.value?.passes?.some(p=>p.id===pass.id&&passAction(p)===action)){
   resultMessage.value='通行状态已变化，请核对后重试'
   return
  }
  const data=await studioCall(store.value,'devices/'+gate.value+'/passes/'+pass.id+'/'+action,{})
  if(version!==epoch)return
  pendingPass={action,id:issue?data.passId:pass.id}
  resultMessage.value=issue?'已提交重新下发，等待门锁回执':'已提交撤销，等待门锁回执'
 }catch(e){if(version===epoch&&e.message)resultMessage.value=e.message}
 finally{sending.value=false}
}
onBeforeUnmount(reset)
</script>
<template>
<section class="studio">
 <div class="bar controls">
  <select v-model="store" aria-label="门店" :disabled="running||starting"><option v-for="s in stores" :key="s.id" :value="s.id">{{s.name}}</option></select>
  <select v-if="gate" v-model="gate" aria-label="入口"><option v-for="g in gates" :key="g.id" :value="g.id">{{g.name}}</option></select>
  <template v-if="running||starting">
   <strong class="record"><Video :size="17"/>{{running?'本机录制中':'连接中'}}</strong>
   <button @click="stop">{{running?'停止录制':'取消连接'}}</button>
  </template>
 </div>
 <p v-if="error" role="alert">{{error}}</p>
 <p v-if="warning||uploadError||previewError" role="alert">{{uploadError||previewError||warning}}</p>
 <QuickTests :store="store" :gate="gate" :active="tab==='studio'"
  :occupants="status?.occupants" :pass-count="lock?.passes?.length"/>
 <div v-if="gate" class="studio-layout">
  <div v-show="tab==='studio'" class="focus">
   <img v-if="qr" class="qr" :src="qr" alt="小程序扫码开门二维码">
   <h3>小程序扫码开门</h3>
   <a v-if="qr" :href="qr" download="MONO-入口码.png">保存二维码</a>
   <button class="solid" :disabled="!qr||!state" @click="terminal=true">全屏模拟</button>
   <a href="#access-credentials">通行凭证</a>
  </div>
  <div v-show="viewing" class="monitor">
   <iframe v-if="showLocal&&viewing" ref="previewFrame" class="local-preview" title="本机局域网 · 萤石 C6c" src="http://127.0.0.1:18765/" allowfullscreen></iframe>
   <div v-show="!showLocal" class="screen">
    <video ref="live" v-show="running&&!selected" muted playsinline autoplay></video>
    <video v-if="replay" controls muted playsinline autoplay :src="replay" @ended="next"></video>
    <img v-else-if="remote&&!running&&!selected" :src="remote" alt="同店实时画面">
    <Camera v-else-if="!running||selected" :size="44"/>
    <span>{{selected?'录像回放':running?(person===null?'本机预览':person?'检测到人形':'现场监测中'):remote?'同店实时画面':'暂无实时画面'}}</span>
   </div>
   <div class="bar">
    <button v-if="selected" @click="play('')">返回实时画面</button>
    <button v-if="localDemo&&!running&&!starting&&!selected" :aria-pressed="showLocal" @click="showLocal=!showLocal">{{showLocal?'关闭局域网预览':'预览本机局域网 C6c'}}</button>
    <template v-if="!running&&!starting&&!showLocal">
     <select v-if="cameras.length>1" v-model="cameraId" aria-label="摄像头">
      <option v-for="(c,i) in cameras" :key="c.deviceId" :value="c.deviceId">{{c.label||'摄像头 '+(i+1)}}</option>
     </select>
     <button class="solid" :disabled="!state?.camera" @click="play('');start()">开启本机摄像头并录制</button>
    </template>
    <span v-if="!showLocal" class="muted">无声 · 同店管理员可查看</span>
   </div>
   <p v-if="!showLocal&&state&&!state.camera" role="alert">本店模拟摄像头未上线</p>
  </div>
  <div v-if="tab==='studio/light'&&status" class="focus lighting">
   <Lightbulb :class="{on:status.lit}" :size="84" :stroke-width="1.3"/>
   <h3>{{status.lit?'灯光已开启':'灯光已关闭'}}</h3>
   <p>{{status.automatic?'自动联动':'未启用自动灯控'}} · {{status.occupants}} 人在场</p>
   <p v-if="status.lit&&status.lightHeldForReview">离场待复核，暂时保持照明</p>
   <p v-else-if="state.remaining!=null">{{state.remaining}} 秒后关灯</p>
   <button class="solid" :disabled="sending||!status.automatic||(status.lit&&(status.occupants>0||status.lightHeldForReview))" @click="control('LIGHT')">{{status.lit?'关灯':'开灯'}}</button>
  </div>
  <div class="side">
   <div class="indicators" v-if="status">
    <span :class="{on:status.opened}"><component :is="status.opened?DoorOpen:DoorClosed"/>{{!online?'已离线':status.opened?'已开门':'已锁定'}}</span>
    <span :class="{on:status.lit}"><Lightbulb/>{{status.lit?'灯亮':'灯灭'}}</span>
    <span><Users/>{{status.occupants}} 人在场</span>
   </div>
   <p v-if="resultMessage" role="status">{{resultMessage}}</p>
   <template v-if="viewing">
    <h3>录像回看</h3>
    <p class="muted">按保存时间 · 最多 120 段或 64 MB</p>
    <div class="rows">
     <button class="clip" v-for="name in clips" :key="name" :class="{on:selected===name}" @click="play(name)">
      <Play :size="15"/>{{time(Number(name.slice(0,13)))}}
     </button>
     <p v-if="!clips.length">暂无录像</p>
    </div>
   </template>
   <template v-else>
    <template v-if="tab==='studio'&&lock?.passes?.length">
     <h3>通行权限</h3>
     <div class="rows grants">
      <div v-for="p in lock.passes" :key="p.id" class="event">
       <div>{{passes[p.state]}} · {{p.orderNo}}<small>{{time(p.validFrom)}} – {{time(p.validTo)}}</small></div>
       <button v-if="passAction(p)" :disabled="sending" @click="changePass(p)">{{passAction(p)==='reissue'?'重新下发':'撤销通行'}}</button>
      </div>
     </div>
    </template>
    <h3>最近动态</h3>
    <div class="rows">
     <div class="event" v-for="(row,i) in state?.events" :key="i">
      <time>{{time(row.at+'Z')}}</time>
      <div>{{labels[row.action]}}<span :class="{on:row.status==='SUCCEEDED'}"> {{results[row.status]}}</span>
       <small v-if="row.orderNo">订单 {{row.orderNo}}</small>
      </div>
     </div>
     <p v-if="!state?.events?.length" class="muted">暂无记录</p>
    </div>
    <details v-if="lock">
     <summary>设备与异常模拟</summary>
     <p class="muted">{{online?'在线':'离线'}}{{lock.battery==null?'':' · 电量 '+lock.battery+'%'}}<template v-if="lock.lock"> · 已下发 {{lock.active}} / 5 · 待下发 {{lock.waiting}} · 已回收 {{lock.revoked}}</template></p>
     <div class="bar">
      <button :disabled="sending" @click="control(online?'OFFLINE':'ONLINE')">{{online?'模拟离线':'恢复上线'}}</button>
      <button :disabled="sending" @click="control('LOW_BATTERY')">低电量</button>
      <button :disabled="sending" @click="control('HUMAN_ALARM')">人形告警</button>
      <button :disabled="sending" @click="control('DOOR_LEFT_OPEN')">门未关</button>
      <button v-if="lock.failed" :disabled="sending" @click="control('RETRY')">重试失败消息</button>
     </div>
    </details>
   </template>
  </div>
 </div>
 <LockTerminal v-if="terminal" :name="gateName" :store="store" :gate="gate" :qr="qr"
  :state="state" :online="!!state&&online" :keypad="!!lock?.lock" @exit="terminal=false"/>
</section>
</template>
<style scoped>
.controls{margin-bottom:22px}
button,select,input{border:1px solid var(--hair-2);background:var(--paper-2);border-radius:8px;padding:9px 14px}
button:hover{background:var(--paper-3)}
button:disabled{opacity:.5;cursor:not-allowed}
input{width:140px;margin-left:5px}
.solid{background:var(--signal);color:#1a0e09;border:none;font-weight:600}
.solid:hover{filter:brightness(1.1);background:var(--signal)}
.record,.clip,.event{display:flex;align-items:center;gap:10px}
.record{margin-left:auto;color:var(--signal)}
.studio-layout{display:grid;grid-template-columns:minmax(0,1.6fr) minmax(315px,1fr);gap:clamp(22px,4vw,64px)}
.monitor,.side{min-width:0}
.focus{border:1px solid var(--hair);background:var(--paper-2);padding:32px 18px;border-radius:16px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:12px;align-self:start;min-height:430px}
.qr{display:block;width:min(100%,340px);border-radius:12px;margin-bottom:6px}
.focus h3{font-size:19px}
.focus a,time,small{color:var(--ink-2)}
.focus form{justify-content:center;margin-top:12px}
.local-preview.wide{position:fixed;inset:0;width:100vw;height:100dvh;border-radius:0;z-index:3000}
.local-preview{display:block;width:100%;height:auto;min-height:320px;border:none;border-radius:12px;margin-bottom:16px;background:#101214;aspect-ratio:4/3}
.screen{aspect-ratio:4/3;background:#09090b;color:#999;border-radius:12px;position:relative;display:grid;place-items:center;overflow:hidden;margin-bottom:16px}
.screen img,.screen video{position:absolute;width:100%;height:100%;object-fit:contain}
.screen span{position:absolute;top:14px;left:14px;background:#000a;padding:7px 10px;border-radius:6px;color:white}
.indicators{display:flex;gap:10px;margin-bottom:30px}
.indicators span{display:grid;justify-items:center;gap:10px;background:var(--paper-2);padding:18px 4px;flex:1;border-radius:10px;white-space:nowrap}
.on{color:var(--ok)}
.grants.rows{max-height:185px;margin-bottom:22px}.grants button{white-space:nowrap}
.rows{margin-top:12px;max-height:340px;overflow:auto}
.event,.clip{width:100%;padding:14px 0;border:0;border-radius:0;border-bottom:1px solid var(--hair);background:none;gap:18px}
.event{align-items:baseline}
small{display:block;font-size:12px;margin-top:4px;overflow-wrap:anywhere}
time{white-space:nowrap;font-size:12px}
details{margin-top:22px}
summary{cursor:pointer;font-weight:500}
p{margin:12px 0}
@media(max-width:960px){.studio-layout{grid-template-columns:1fr}.focus{min-height:320px}.qr{width:min(100%,265px)}.record{margin-left:0}}
</style>
