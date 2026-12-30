<script setup>
import {ref,computed} from 'vue'
import {phoneReminders as service} from '../phoneReminders'
import {timing} from '../reminders.mjs'
import {token} from '../api'
import MonoIcon from './MonoIcon.vue'

const emit=defineEmits(['expired'])
const config=ref(null),options=ref(service.preferences()),pending=ref(''),warning=ref('')
const canCalendar=typeof wx.addPhoneCalendar==='function'
const sections=computed(()=>[
  {key:'wechat',title:'微信服务通知',note:'允许订阅时勾选「总是保持以上选择」，以后预约可减少弹窗。'},
  {key:'calendar',title:'手机日历',note:canCalendar?'预约成功或入场后添加。取消预约、提前离场或续时后，旧日程需在日历中手动删除。':'当前微信版本不支持添加日历。'}
].map(group=>({...group,items:['ENTRY','END'].map(kind=>{
  const enabled=!!options.value[group.key]?.[kind]
  const available=group.key==='calendar'?canCalendar:!!config.value?.templates?.[kind]&&!!wx.requestSubscribeMessage
  return {kind,enabled,disabled:!enabled&&!available,name:kind==='ENTRY'?'预约入场':'训练结束',
    note:available?(kind==='ENTRY'?'开始前 ':'结束前 ')+timing[kind]+' 分钟':'暂不可用'}
})})))
async function load(){
  config.value=await service.load(true)
  if(!token())return emit('expired')
  options.value=service.preferences()
  warning.value=!config.value||config.value.offline?'微信提醒加载失败，点此重试':''
}
async function change(channel,item){
  if(pending.value||item.disabled||!config.value)return
  pending.value=channel+item.kind
  try{
    await service.toggle(channel,item.kind,!item.enabled)
    options.value=service.preferences()
  }catch(e){
    uni.showToast({title:e.errCode===20004?'请在微信设置中允许通知':e.message||'微信未授权',icon:'none'})
  }finally{pending.value=''}
}
function settings(){wx.openSetting({withSubscriptions:true})}
load()
</script>
<template>
  <view class="reminder-settings">
    <view v-if="warning" class="retry" role="button" @tap="load">{{warning}}</view>
    <view v-if="!config&&!warning" class="hint">正在读取提醒设置…</view>
    <template v-if="config">
      <view v-for="section in sections" :key="section.key" class="section">
        <view class="heading">{{section.title}}</view>
        <view v-for="item in section.items" :key="item.kind" class="choice"
          role="switch" :aria-checked="item.enabled" :aria-disabled="item.disabled||!!pending"
          :aria-label="section.title+' '+item.name+' '+item.note" @tap="change(section.key,item)">
          <view class="name">{{item.name}}</view>
          <text class="time">{{item.note}}</text>
          <view class="toggle" :class="{on:item.enabled,dim:item.disabled||pending===section.key+item.kind}"><view/></view>
        </view>
        <view class="hint">{{section.note}}</view>
      </view>
      <view class="settings" role="button" @tap="settings">微信授权设置<MonoIcon name="ChevronRight" tone="arrow" :size="17"/></view>
      <view class="hint">偏好仅保存在本机，关闭后不撤销已订阅的消息。</view>
    </template>
  </view>
</template>
<style scoped>
.section{margin-top:23px;padding-bottom:21px;border-bottom:1px solid #2a2a2f}
.heading{font-size:18px;font-weight:600;margin-bottom:8px}
.choice,.settings{display:flex;align-items:center;gap:13px;min-height:54px;font-size:16px}
.name{flex:1}
.time,.hint{color:#aaaab2;font-size:13px;line-height:1.6}
.hint{margin-top:6px}
.toggle{width:44px;height:26px;border-radius:14px;background:#47474d;flex-shrink:0}
.toggle view{width:22px;height:22px;border-radius:50%;margin:2px;background:white;transition:transform .16s}
.on{background:#ff8254}
.on view{transform:translateX(18px)}
.dim{opacity:.45}
.settings{margin-top:6px;justify-content:space-between}
.retry{padding:16px 0;color:#ff976d}
</style>
