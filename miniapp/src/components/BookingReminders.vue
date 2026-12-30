<script setup>
import {ref,computed,watch} from 'vue'
import MonoIcon from './MonoIcon.vue'
import {request,token,localMember} from '../api'
import {askForReminders,reminderChoices} from '../reminders.mjs'

const props=defineProps({orderId:String})
const emit=defineEmits(['expired'])
const options=ref(),saving=ref(false),unsaved=ref([])
const choices=computed(()=>reminderChoices(options.value))
const title=computed(()=>{
  if(saving.value)return '正在订阅…'
  if(unsaved.value.length)return '重试保存提醒'
  if(!choices.value.length)return '已订阅微信提醒'
  if(choices.value.length===2)return '订阅入场和续时提醒'
  return choices.value[0][0]==='ENTRY'?'订阅入场提醒':'订阅续时提醒'
})
const timing=computed(()=>Object.keys(options.value?.templates||{}).map(kind=>
  kind==='ENTRY'?'开始前 30 分钟':'结束前 10 分钟').join(' · '))
const notify=title=>uni.showToast({title,icon:'none'})
const path=id=>'/orders/'+id+'/reminders'

watch(()=>props.orderId,async id=>{
  options.value=undefined
  unsaved.value=[]
  if(!id||localMember||typeof wx==='undefined'||!wx.requestSubscribeMessage)return
  try{
    const data=await request(path(id))
    if(props.orderId===id)options.value=data
  }catch{
    if(!token())emit('expired')
  }
},{immediate:true})

async function subscribe(){
  if(saving.value||!choices.value.length)return
  const id=props.orderId,auth=token()
  saving.value=true
  try{
    const accepted=unsaved.value.length?unsaved.value:await askForReminders(wx,choices.value)
    if(id!==props.orderId||token()!==auth)return
    if(!accepted.length)return notify('未订阅提醒')
    unsaved.value=accepted
    const data=await request(path(id),{accepted})
    if(id!==props.orderId)return
    options.value=data
    unsaved.value=[]
    const saved=accepted.filter(value=>data.subscribed.includes(value))
    if(!saved.length)return notify('提醒已失效，请刷新')
    notify(choices.value.length?'已订阅部分提醒':'已订阅微信提醒')
  }catch(e){
    if(!token())emit('expired')
    else if(unsaved.value.length)notify('保存失败，请重试')
    else notify(e.errCode===20004?'请在小程序设置中开启通知':'未能开启微信提醒')
  }finally{saving.value=false}
}
</script>
<template>
  <view v-if="timing" class="reminders" :role="choices.length?'button':'text'"
    :aria-label="title+'，'+timing" :aria-disabled="saving||!choices.length" @tap="subscribe">
    <MonoIcon name="Bell" :size="19"/>
    <view class="action">{{title}}<view class="time">{{timing}}</view></view>
    <MonoIcon v-if="choices.length&&!saving" name="ChevronRight" tone="arrow" :size="17"/>
  </view>
</template>
<style scoped>
.reminders{display:flex;align-items:center;gap:12px;padding:12px 0;font-size:16px}
.action{flex:1;min-width:0}
.time{font-size:12px;color:#aaaab2;margin-top:2px}
</style>
