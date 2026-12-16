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
.confirmation{padding:46rpx 38rpx calc(38rpx + env(safe-area-inset-bottom));border-radius:36rpx 36rpx 0 0;background:#1b1b1f;border-top:1px solid #36363a;color:#fafafa}
.heading{font-size:38rpx;line-height:1.35;font-weight:600}
.explanation{font-size:29rpx;line-height:1.65;color:#c0c0c8;margin:18rpx 0 38rpx;max-height:40vh;overflow:auto}
.choices{display:flex;gap:20rpx}
.choices button{flex:1;font-size:30rpx;font-weight:550;margin:0;border-radius:20rpx;min-height:92rpx;line-height:92rpx}
.cancel{background:#2c2c31;color:#fafafa}
.accept{background:#ff794e;color:#201009}
.choices button::after{border:none}
</style>
