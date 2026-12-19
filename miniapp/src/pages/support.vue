<script setup>
import MonoHeader from '../components/MonoHeader.vue'
import MonoIcon from '../components/MonoIcon.vue'
import RecordRow from '../components/RecordRow.vue'
import {openScreen} from '../navigation.mjs'
import {ref,computed} from 'vue'
import {onLoad,onShow,onPullDownRefresh} from '@dcloudio/uni-app'
import {request} from '../api'
import {serviceTitles as titles,serviceStatus as status,support} from '../support.mjs'
import {paymentLabel} from '../history.mjs'
import {money} from '../time.mjs'
import {supportTime as time,inboxRows} from '../supportTime.mjs'
const mode=ref(''),context=ref({}),stores=ref([]),store=ref({}),text=ref(''),photo=ref(''),rows=ref([]),task=ref(),busy=ref(false),error=ref(''),page=ref(1),more=ref(false)
const eventTime=value=>time(value,import.meta.env.VITE_SUPPORT_JDBC_ZONE==='Asia/Shanghai')
const now=ref(Date.now())
const messages=computed(()=>inboxRows(rows.value,now.value,import.meta.env.VITE_SUPPORT_JDBC_ZONE==='Asia/Shanghai'))
const unreadCount=computed(()=>rows.value.filter(row=>row.unread).length)
const preview=computed(()=>photo.value?'data:image/jpeg;base64,'+photo.value:'')
const sos=computed(()=>mode.value==='SOS')
const notice=title=>uni.showToast({title,icon:'none'})
async function run(fn,toastOnError=false){
 if(busy.value)return
 busy.value=true;error.value=''
 try{await fn()}catch(e){
  if(toastOnError)notice(e.message||'操作失败，请重试')
  else error.value=(e.message||'加载失败').replace(/，请重试$/,'')
 }finally{busy.value=false}
}
function title(){uni.setNavigationBarTitle({title:titles[mode.value]||'会员服务'})}
async function refresh(append=false){
 now.value=Date.now()
 if(mode.value==='detail'){
  task.value=await request('/support/'+context.value.id)
  photo.value=task.value.photo||''
 }else if(['messages','cases'].includes(mode.value)){
  const next=append?page.value+1:1
  const data=await request((mode.value==='messages'?'/messages':'/support')+'?page='+next)
  rows.value=append?[...rows.value,...data]:data;page.value=next;more.value=data.length===50
 }else if(mode.value==='APPEAL'){
  const next=append?page.value+1:1
  const list=await request('/support/payments?page='+next+params(context.value,['paymentId','memberCardId','visitId']))
  rows.value=append?[...rows.value,...list]:list
  page.value=next;more.value=list.length===50
  if(!append){
   const selected=list.find(x=>String(x.id)===String(payment.value?.id))
   payment.value=null;store.value={};stores.value=[]
   if(selected||context.value.paymentId&&list.length===1)await selectPayment(selected||list[0])
  }
 }else await loadStores(context.value)
}
const payment=ref()
const params=(q,keys)=>keys.filter(k=>q[k]).map(k=>'&'+k+'='+encodeURIComponent(q[k])).join('')
const business=p=>(p.memberCardId?(p.kind==='REFUND'?'退卡':'购卡'):p.visitId?'超时':'预约')+(p.kind==='REFUND'?'退款':'支付')
async function loadStores(q){
 store.value={}
 const bound=!!(q.orderId||q.visitId)
 const list=await request('/support/stores'+(bound?'?'+params(q,['orderId','visitId']).slice(1):''))
 stores.value=list.filter(x=>(!q.merchantId||String(x.merchantId)===String(q.merchantId))&&(!q.storeId||String(x.id)===String(q.storeId)))
 if(stores.value.length===1)store.value=stores.value[0]
}
async function selectPayment(p){
 await loadStores(p)
 payment.value=p
}
function submit(){
 if(!store.value.id)return notice('请选择所在门店')
 if(!sos.value&&!text.value.trim())return notice('请填写问题描述')
 run(async()=>{
  const q=payment.value?{paymentId:payment.value.id}:context.value
  const result=await request('/support',{category:mode.value,storeId:store.value.id,orderId:q.orderId,visitId:q.visitId,paymentId:q.paymentId,description:text.value.trim()||'需要现场协助',photo:photo.value||null})
  context.value={id:result.id};mode.value='detail';title();photo.value='';await refresh()
 })
}
function choose(){
 uni.chooseImage({count:1,sizeType:['compressed'],success:async res=>{
  if(res.tempFiles[0].size>3145728)return notice('图片请小于 3 MB')
  const path=res.tempFilePaths[0]
  // #ifdef MP-WEIXIN
  uni.getFileSystemManager().readFile({filePath:path,encoding:'base64',success:r=>photo.value=r.data,fail:()=>notice('图片读取失败')})
  // #endif
  // #ifdef H5
  const reader=new FileReader()
  reader.onload=()=>photo.value=String(reader.result).split(',')[1]
  reader.onerror=()=>notice('图片读取失败')
  reader.readAsDataURL(res.tempFiles[0])
  // #endif
 }})
}
function call(){
 if(store.value.phone)uni.makePhoneCall({phoneNumber:store.value.phone})
}
function read(row){
 if(row&&!row.unread&&!row.task&&!row.order&&!row.payment)return
 run(async()=>{
  if(!row||row.unread)await request('/messages/'+(row?.mid||'all')+'/read',{})
  for(const item of rows.value)if(!row||item.mid===row.mid)item.unread=false
  if(row?.task)support('detail',{id:row.task})
  if(row?.order)openScreen('reservation',{order:{id:row.order}})
  if(row?.payment)uni.navigateTo({url:'/pages/details?p=payment&id='+encodeURIComponent(row.payment)})
 },true)
}
onLoad(q=>{context.value={...q};mode.value=q.mode;title()})
onShow(()=>run(refresh))
onPullDownRefresh(()=>run(refresh).finally(()=>uni.stopPullDownRefresh()))
</script>
<template>
<view class="shell service" :class="{inbox:mode==='messages',records:mode==='cases'||mode==='detail'}">
 <MonoHeader :title="titles[mode]||'会员服务'"/>
 <view v-if="busy" class="loading"/>
 <view v-if="error" class="flex warning" role="button" @tap="run(refresh)"><text class="grow">{{error}}</text><text>重试</text></view>
 <template v-if="mode==='cases'">
  <view class="flex shortcuts">
   <view @tap="support('FAULT')" role="button"><uni-icons type="compose" color="#ff865a" :size="24"/>故障反馈</view>
   <view @tap="support('APPEAL')" role="button"><uni-icons type="wallet" color="#ff865a" :size="24"/>费用申诉</view>
   <view @tap="support('SOS')" role="button"><uni-icons type="phone" color="#ff865a" :size="24"/>现场求助</view>
  </view>
  <view class="title">处理记录</view>
  <RecordRow v-for="(r,i) in rows" :key="r.id" :first="i===0" icon="MessageCircle" :title="titles[r.category]"
    :subtitle="r.description" :note="r.storeName+' · '+time(r.createdAt)" :amount="status[r.status]" :highlight="r.status!=='RESOLVED'"
    quiet link @select="support('detail',{id:r.id})"/>
 </template>
 <template v-else-if="mode==='messages'">
  <view v-if="unreadCount" class="flex inbox-tools">
   <text>{{more?'有未读消息':unreadCount+' 条未读'}}</text>
   <button class="mark-all" :disabled="busy" @tap="read()"><MonoIcon name="CheckCheck" tone="accent" :size="17"/>全部已读</button>
  </view>
  <view v-for="r in messages" :key="r.mid" class="message-wrap">
   <view v-if="r.heading" class="group">{{r.heading}}</view>
   <view class="message" :class="{fresh:r.unread,ruled:!r.heading}"
     :role="r.unread||r.task||r.order||r.payment?'button':undefined" :hover-class="r.unread||r.task||r.order||r.payment?'pressed':'none'" @tap="read(r)">
    <view class="badge"><MonoIcon :name="r.icon" :tone="r.unread?'accent':'muted'" :size="19"/></view>
    <view class="grow">
     <view class="flex message-head">
      <view class="grow message-title">{{r.title}}<text v-if="r.unread" class="unread" aria-label="未读"/></view>
      <text class="message-time">{{r.time}}</text>
     </view>
     <view class="message-body">{{r.body}}</view>
     <view v-if="r.task" class="progress-link">查看进度 <MonoIcon name="ChevronRight" tone="accent" :size="14"/></view>
    </view>
   </view>
  </view>
 </template>
 <template v-else-if="mode==='detail'">
  <template v-if="task">
   <view class="muted">{{task.storeName}} · {{titles[task.category]}}</view>
   <view class="big">{{status[task.status]}}</view>
   <view v-if="task.category==='SOS'&&task.status!=='RESOLVED'" class="warning">如有人身危险，请立即拨打 110 或 120。</view>
   <view class="caseRow"><view>{{task.description}}</view><view class="muted" v-if="task.orderNo">预约单 {{task.orderNo}}</view>
   <image v-if="photo" :src="preview" mode="widthFix" class="photo"/></view>
   <view class="row" v-for="p in task.payments" :key="p.paymentNo">{{paymentLabel(p.channel)}} · {{p.kind==='RECEIPT'?'收款':'退款'}}<text>{{money(p.amountCent)}}</text></view>
   <view class="title">处理进度</view>
   <view class="step" v-for="(h,i) in task.history" :key="i"><view class="flex">{{h.action}}<text class="muted">{{eventTime(h.createdAt)}}</text></view><view class="sub">{{h.content}}</view></view>
   <view class="step" v-if="task.resolution&&task.history[task.history.length-1]?.action!=='已办结'">已办结<view class="sub">{{task.resolution}}</view></view>
   <button class="line" v-if="task.status!=='RESOLVED'" @tap="run(refresh)">刷新进度</button>
  </template>
 </template>
 <template v-else>
  <view v-if="sos" class="warning">如有人身危险，请立即拨打 110 或 120。门店消息可能无法即时响应。</view>
  <template v-if="mode==='APPEAL'&&!payment">
   <view class="title">选择申诉交易</view>
   <RecordRow v-for="(r,i) in rows" :key="r.id" :first="i===0" icon="CreditCard" accent link
     :title="business(r)+' · '+(r.storeName||r.merchantName)" :subtitle="paymentLabel(r.channel)+' · '+time(r.completedAt)"
     :note="r.paymentNo" :amount="money(r.amountCent)" @select="run(()=>selectPayment(r))"/>
   <view v-if="!busy&&!error&&!rows.length" class="empty">暂无可申诉的收退款记录</view>
   <button v-if="more" class="line" :disabled="busy" @tap="run(()=>refresh(true),true)">加载更多</button>
  </template>
  <template v-else>
  <view class="caseRow" v-if="payment">
   <view class="flex">{{business(payment)}} · {{money(payment.amountCent)}} <text v-if="!context.paymentId" class="signal" @tap="payment=null">重选交易</text></view>
   <view class="sub">{{payment.merchantName}} · {{paymentLabel(payment.channel)}}</view>
   <view class="muted">{{payment.paymentNo}}</view>
  </view>
  <view class="warning" v-if="!busy&&!stores.length">暂无可受理的门店，无法提交{{titles[mode]}}</view>
  <picker v-else-if="stores.length" :range="stores" range-key="name" :disabled="stores.length===1" @change="store=stores[$event.detail.value]">
    <view class="row">所在门店 <text>{{store.name||'请选择'}} {{store.status==='CLOSED'?'（已关闭）':stores.length===1?'':'›'}}</text></view>
  </picker>
  <view class="row" v-if="store.phone" @tap="call">联系门店 <text class="signal">{{store.phone}}</text></view>
  <view class="row" v-if="!payment&&(context.visitId||context.orderId)">{{context.visitId?'到店记录':context.paymentId?'交易记录':'预约记录'}} <text>#{{context.visitId||context.paymentId||context.orderId}}</text></view>
  <view class="title">{{sos?'位置与情况（选填）':'问题描述'}}</view>
  <textarea v-model="text" maxlength="500" :placeholder="sos?'例如，在自由力量区需要帮助':'请描述遇到的问题'"/>
  <view v-if="!sos" class="row" @tap="choose">补充图片 <text class="signal">{{photo?'更换图片':'添加图片'}}</text></view>
  <view v-if="photo"><image :src="preview" mode="widthFix" class="photo"/><text class="muted" @tap="photo=''">移除</text></view>
  <view v-if="stores.length" class="dock"><button :disabled="busy||!store.id" @tap="submit">{{sos?'向门店求助':mode==='APPEAL'?'提交申诉':'提交反馈'}}</button></view>
  </template>
 </template>
 <template v-if="mode==='cases'||mode==='messages'">
  <view class="empty" v-if="!busy&&!error&&!rows.length">{{mode==='cases'?'暂无处理记录':'暂无消息'}}</view>
  <button v-if="more" class="line" :disabled="busy" @tap="run(()=>refresh(true),true)">加载更多</button>
 </template>
</view>
</template>
<style>
/* 微信构建会用后一个 style 块覆盖外链样式，公共规则和页面规则必须一同打包。 */
@import './mono.css';
.service.records,.service.inbox{padding-bottom:calc(32px + env(safe-area-inset-bottom))}
.inbox .inbox-tools{min-height:44px;color:#bdbdc5}
.inbox .mark-all{margin:0;padding:0;gap:6px;width:auto;background:transparent;color:var(--accent);font-size:14px;font-weight:400;line-height:1.55;min-height:44px;display:flex;align-items:center}
.inbox .group{margin-top:15px;color:#9c9ca7;font-size:12px}
.inbox .message{display:flex;align-items:flex-start;gap:12px;padding:15px 0 17px;overflow-wrap:anywhere}
.inbox .ruled{border-top:1px solid #242428}
.inbox .pressed{opacity:.55}
.inbox .message-head{gap:6px}
.inbox .message-title{flex:0 1 auto;font-size:16px;font-weight:500;color:#dedee2}
.inbox .fresh .message-title{color:white;font-weight:600}
.inbox .unread{margin:0 0 3px 7px}
.inbox .message-time{flex-shrink:0;white-space:nowrap;font-size:12px;color:var(--muted)}
.inbox .message-body{margin-top:4px;line-height:1.65;color:#bdbdc5;white-space:pre-wrap}
.inbox .progress-link{min-height:22.68px;margin-top:6px;color:var(--accent)}
@media(max-width:370px){.inbox .message{gap:8px}.inbox .badge{width:30px;height:30px}.inbox .message-title{font-size:14px}}
.inbox .empty{text-align:center;padding-top:22vh}
.service .title{margin:21px 0 10px}.service .big{margin:9px 0 19px}
.service .shortcuts>view{flex:1;display:flex;flex-direction:column;gap:7px;padding:16px 0;align-items:center;background:var(--panel);border-radius:12px;font-size:13px}
.service .caseRow{padding:16px 0;border-bottom:1px solid var(--edge);overflow-wrap:anywhere}
.service .caseRow .sub,.service .step .sub,.service .caseRow .muted{margin-top:5px}
.service textarea{background:var(--panel);width:100%;height:130px;border-radius:12px;padding:12px;box-sizing:border-box}
.service .photo{width:100px;border-radius:9px;margin:11px 12px 0 0}
.service .step{margin-left:6px;border-left:1px solid var(--edge);padding:0 0 21px 16px;position:relative}
.service .step:before{content:'';position:absolute;top:6px;left:-4px;width:7px;height:7px;border-radius:50%;background:#ff865a}
</style>
