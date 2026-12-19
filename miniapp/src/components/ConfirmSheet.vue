<script setup>
import {ref, nextTick, onBeforeUnmount} from 'vue'
const popup=ref()
const message=ref({})
const sequence=ref(0)
let resolve
function ask(title,content,action='确认'){
  if(resolve)return false
  message.value={title,content,action}
  // uni-popup keeps its closing instance mounted during the exit transition.
  sequence.value++
  return new Promise(done=>{
    resolve=done
    nextTick(()=>{if(resolve===done)popup.value.open()})
  })
}
function finish(answer){
  const done=resolve
  resolve=null
  done?.(answer)
}
function choose(answer){
  finish(answer)
  popup.value.close()
}
function onChange(event){
  if(!event.show)finish(false)
}
onBeforeUnmount(()=>finish(false))
defineExpose({ask})
</script>
<template>
 <uni-popup :key="sequence" ref="popup" type="bottom" mask-background-color="rgba(0,0,0,0.68)" :safe-area="false" @change="onChange">
  <view class="confirmation" role="dialog" :aria-label="message.title" @touchmove.stop.prevent>
   <view class="heading">{{message.title}}</view>
   <view class="explanation">{{message.content}}</view>
   <view class="choices">
    <button class="cancel" @tap="choose(false)">取消</button>
    <button class="accept" @tap="choose(true)">{{message.action}}</button>
   </view>
  </view>
 </uni-popup>
</template>
<style scoped>
.confirmation{padding:23px 19px calc(19px + env(safe-area-inset-bottom));border-radius:18px 18px 0 0;background:#202024;border-top:1px solid #36363a;color:#fafafa}
.heading{font-size:19px;line-height:1.35;font-weight:600}
.explanation{font-size:14px;line-height:1.65;color:#c0c0c8;margin:9px 0 19px;max-height:40vh;overflow:auto}
.choices{display:flex;gap:10px}
.choices button{flex:1;font-size:15px;font-weight:550;margin:0;border-radius:14px;min-height:46px;line-height:46px}
.cancel{background:#2c2c31;color:#fafafa}
.accept{background:#ff865a;color:#20130d}
.choices button::after{border:none}
</style>
