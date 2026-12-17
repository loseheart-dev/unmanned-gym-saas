<script setup>
import {ref,computed,onMounted,onBeforeUnmount,watch} from 'vue'
import {LockKeyhole,LockKeyholeOpen,Delete,Minimize} from '@lucide/vue'
import {studioCall} from './api.js'

const props=defineProps({store:String,gate:String,name:String,qr:String,online:Boolean,state:Object,keypad:Boolean})
const emit=defineEmits(['exit'])
const panel=ref(),digits=ref(''),message=ref(''),pending=ref(false),opened=ref(false)
const ready=computed(()=>props.online&&props.keypad&&!pending.value&&!opened.value)
let idle,closeDoor,deadline,alive=true,native=false
const seen=new Set()
let baseline=0
function reset(){
 clearTimeout(idle)
 digits.value=''
}
function exit(){
 if(!alive)return
 alive=false
 reset()
 emit('exit')
}
function fullscreen(){
 if(document.fullscreenElement)native=true
 else if(native)exit()
}
function key(event){
 if(event.ctrlKey||event.metaKey||event.altKey)return
 const input=event.key
 if(input==='Escape'){event.preventDefault();exit();return}
 if(!/^(\d|Enter|Backspace|Delete|Clear)$/.test(input))return
 event.preventDefault()
 if(!event.repeat)press(input)
}
async function press(key){
 if(!ready.value)return
 clearTimeout(idle)
 message.value=''
 if(key==='Enter'){
  if(digits.value.length!==6){message.value='请输入六位临时密码';idle=setTimeout(reset,20000);return}
  const code='67#'+digits.value
  reset()
  pending.value=true
  message.value='等待门锁回执'
  try{
   await studioCall(props.store,'devices/'+props.gate,{event:'PIN',code})
   if(!alive||!pending.value)return
   deadline=setTimeout(()=>{pending.value=false;message.value='未收到回执，请核对门锁状态'},12000)
  }catch{
   if(!alive||!pending.value)return
   pending.value=false
   message.value='密码无效、已使用或不在预约时段'
  }
  return
 }
 if(key==='Backspace')digits.value=digits.value.slice(0,-1)
 else if(key==='Delete'||key==='Clear')reset()
 else if(digits.value.length<6)digits.value+=key
 idle=setTimeout(reset,20000)
}
// 首次快照只建立基线。用服务器时间和回执编号排除重放、旧事件和仍在等待中的指令。
watch(()=>props.state,state=>{
 if(!state)return
 const now=Date.parse(state.observedAt)
 const fresh=[]
 for(const row of state.events){
  if(!['OPEN','ENTRY'].includes(row.action)||!['SUCCEEDED','PROCESSED','FAILED','UNKNOWN','IGNORED'].includes(row.status))continue
  const at=Date.parse(row.at+'Z')
  if(baseline&&row.receiptId&&!seen.has(row.receiptId)&&at>baseline&&now-at<6000)fresh.push(row)
  seen.add(row.receiptId)
 }
 if(!baseline)baseline=now
 const result=fresh[0]
 if(!result||!props.online)return
 reset()
 clearTimeout(deadline)
 clearTimeout(closeDoor)
 pending.value=false
 opened.value=['SUCCEEDED','PROCESSED'].includes(result.status)
 message.value=opened.value?'':'开门未成功，请联系门店'
 closeDoor=setTimeout(()=>opened.value=false,4500)
},{immediate:true})
watch(()=>props.online,on=>{if(!on){reset();pending.value=opened.value=false;message.value='';clearTimeout(deadline)}})
onMounted(()=>{
 panel.value.showModal()
 window.addEventListener('keydown',key)
 window.addEventListener('blur',reset)
 document.addEventListener('fullscreenchange',fullscreen)
 if(!document.fullscreenElement)document.documentElement.requestFullscreen?.().catch(()=>{})
})
onBeforeUnmount(()=>{
 alive=false
 reset()
 clearTimeout(closeDoor)
 clearTimeout(deadline)
 window.removeEventListener('keydown',key)
 window.removeEventListener('blur',reset)
 document.removeEventListener('fullscreenchange',fullscreen)
 panel.value.close()
 if(native&&document.fullscreenElement)document.exitFullscreen().catch(()=>{})
})
</script>
<template>
<Teleport to="body">
 <dialog ref="panel" class="lock-terminal" aria-label="模拟门锁" @cancel.prevent="exit" :class="{opened}">
  <div class="terminal-head">
   <strong>{{name}}</strong>
   <span role="status"><component :is="opened?LockKeyholeOpen:LockKeyhole" :size="25"/>{{!online?'门锁离线':opened?'已开门':'已锁定'}}</span>
   <button @click="exit"><Minimize :size="18"/>退出</button>
  </div>
  <div class="terminal-main">
   <div class="scan">
    <img :src="qr" alt="小程序扫码开门二维码">
    <h2>小程序扫码开门</h2>
   </div>
   <div class="keypad" v-if="keypad">
    <h2>临时密码</h2>
    <div class="dots" :aria-label="'已输入 '+digits.length+' 位'"><i v-for="n in 6" :key="n" :class="{filled:n<=digits.length}"/></div>
    <div class="keys">
     <button v-for="n in [1,2,3,4,5,6,7,8,9,'Clear',0,'Backspace']" :key="n" :disabled="!ready" @click="press(String(n))">
      <Delete v-if="n==='Backspace'" aria-label="删除" :size="26"/><small v-else-if="n==='Clear'">清空</small><template v-else>{{n}}</template>
     </button>
    </div>
    <button class="accept" :disabled="!ready||digits.length!==6" @click="press('Enter')">确认开门</button>
   </div>
  </div>
  <div class="feedback" aria-live="polite">{{!online?'设备离线，请联系门店':opened?'请通行':message}}</div>
 </dialog>
</Teleport>
</template>
<style scoped>
:global(body:has(.lock-terminal[open])){overflow:hidden}
:global(body:has(.lock-terminal[open]) #app){visibility:hidden}
.lock-terminal{transition:none;transform:none;border-radius:0;margin:0;inset:0;width:100vw;height:100dvh;max-width:none;max-height:none;padding:0 5vw;border:none;background:#101113;color:#f5f5f6;box-sizing:border-box}
.lock-terminal[open]{display:grid;grid-template-rows:13vh 1fr 10vh}
.terminal-head,.terminal-head span,button,.terminal-main,.dots{display:flex;align-items:center;justify-content:center}
.terminal-head{display:grid;grid-template-columns:1fr auto 1fr;border-bottom:1px solid #333;font-size:clamp(19px,2vw,33px)}
.terminal-head span,button{gap:.6em}
.terminal-head button{justify-self:end;padding:10px 19px;font-size:17px}
.terminal-main{gap:clamp(45px,10vw,230px)}
.scan,.keypad{text-align:center}
.scan img{display:block;width:min(37vw,58vh,610px);border-radius:4%;margin-bottom:3vh}
h2{text-align:center;margin:0;font-weight:550;font-size:clamp(20px,3.2vh,40px)}
.keypad{width:min(31vw,48vh,520px)}
.dots{gap:2.6vh;height:9vh}
.dots i{width:1.7vh;height:1.7vh;border-radius:50%;border:2px solid #89898d}
.filled{background:white}
.keys{display:grid;grid-template-columns:repeat(3,1fr);gap:1.2vh}
button{border:1px solid #424347;background:#222327;border-radius:15px;color:inherit;cursor:pointer}
.keys button,.accept{font-size:clamp(22px,4vh,44px);font-weight:500;height:9.6vh}
button:active{background:#48494d;transform:scale(.97)}
button:disabled{opacity:.47;cursor:default}
small{font-size:2.4vh}
.accept{width:100%;margin-top:1.6vh;color:#101113;background:#ff784d;font-size:clamp(19px,2.7vh,33px)}
.feedback{text-align:center;color:#ff916c;font-size:clamp(19px,3vh,35px)}
.opened .terminal-head span,.opened .feedback{color:#76e3ab}
.opened .terminal-head span{animation:unlock .45s ease-out}
@keyframes unlock{from{transform:translateY(9px) scale(.9);opacity:.3}to{transform:none;opacity:1}}
@media(max-aspect-ratio:1/1){.terminal-main{flex-direction:column;gap:3vh}.scan img{width:27vh;margin:auto auto 1vh}.keypad{width:min(80vw,40vh)}.keys button,.accept{height:6vh}.dots{height:5vh}.terminal-head{font-size:16px}}
</style>
