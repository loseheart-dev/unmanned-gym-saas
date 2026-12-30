<script setup>
import {ref,watch,onUnmounted} from 'vue'
import {phoneReminders as service} from '../phoneReminders'
import {timing} from '../reminders.mjs'
import MonoIcon from './MonoIcon.vue'
const props=defineProps({kind:String,record:Object,place:String})
const result=ref(null),busy=ref(false)
let version=0
async function add(retry=false){
  const id=++version
  result.value=null
  busy.value=true
  try{
    await service.load()
    if(id!==version)return
    const entry=await service.add(props.kind,props.record,props.place,retry)
    if(id===version)result.value=entry
  }catch{
    if(id===version)uni.showToast({title:'无法保存日历状态',icon:'none'})
  }finally{if(id===version)busy.value=false}
}
onUnmounted(()=>{version++})
watch(()=>[props.record.id,props.record.status,props.record.reviewRequired,props.record.startAt,props.record.authorizedEndAt],()=>add(),{immediate:true})
function retry(){
  if(busy.value)return
  if(result.value.issue==='请允许微信添加日历')wx.openSetting({success:()=>add(true)})
  else add(true)
}
</script>
<template>
  <view v-if="result" class="event">
    <view class="status">
      <MonoIcon name="CalendarDays" tone="item" :size="18"/>
      <text v-if="result.saved">已添加日历 · 提前 {{timing[kind]}} 分钟提醒</text>
      <template v-else><text>{{result.issue}}</text><view role="button" class="retry" @tap="retry">重试</view></template>
    </view>
    <view v-if="result.changed" class="old">请在手机日历中删除旧的结束提醒。</view>
  </view>
</template>
<style scoped>
.event{margin:12px 0;color:#bcbcc3;font-size:13px}
.status{display:flex;align-items:center;gap:10px;min-height:32px}
.status text{flex:1}
.retry{color:#ff976d;line-height:44px}
.old{margin-top:4px}
</style>
