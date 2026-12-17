<script setup>
import {ref,computed} from 'vue'
import {onLoad,onShow,onPullDownRefresh} from '@dcloudio/uni-app'
import {request} from '../api'
import {serviceTitles as titles,serviceStatus as status,support} from '../support.mjs'
import {paymentLabel} from '../history.mjs'
import {stamp,money} from '../time.mjs'
const mode=ref(''),context=ref({}),stores=ref([]),store=ref({}),text=ref(''),photo=ref(''),rows=ref([]),task=ref(),busy=ref(false),error=ref(''),page=ref(1),more=ref(false)
const time=x=>x?stamp(/(Z|[+-]\d\d:\d\d)$/.test(x)?x.replace(' ','T'):x+'Z'):''
const preview=computed(()=>photo.value?'data:image/jpeg;base64,'+photo.value:'')
const sos=computed(()=>mode.value==='SOS')
const notice=title=>uni.showToast({title,icon:'none'})
async function run(fn){
 if(busy.value)return
 busy.value=true;error.value=''
 try{await fn()}catch(e){error.value=e.message||'加载失败，请重试'}finally{busy.value=false}
}
function title(){uni.setNavigationBarTitle({title:titles[mode.value]||'会员服务'})}
async function refresh(append=false){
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
 run(async()=>{
  if(!row||row.unread)await request('/messages/'+(row?.mid||'all')+'/read',{})
  if(row)row.unread=false
  else rows.value.forEach(x=>x.unread=false)
  if(row?.taskId)support('detail',{id:row.taskId})
 })
}
onLoad(q=>{context.value={...q};mode.value=q.mode;title()})
onShow(()=>run(refresh))
onPullDownRefresh(()=>run(refresh).finally(()=>uni.stopPullDownRefresh()))
</script>
<template>
<view class="shell service">
 <view v-if="busy" class="loading"/>
 <view v-if="error" class="warning" @tap="run(refresh)">{{error}} · 重试</view>
 <template v-if="mode==='cases'">
  <view class="flex shortcuts">
   <view @tap="support('FAULT')" role="button"><uni-icons type="compose" color="#ff7147" :size="24"/>故障反馈</view>
   <view @tap="support('APPEAL')" role="button"><uni-icons type="wallet" color="#ff7147" :size="24"/>费用申诉</view>
   <view @tap="support('SOS')" role="button"><uni-icons type="phone" color="#ff7147" :size="24"/>现场求助</view>
  </view>
  <view class="title">处理记录</view>
  <view v-for="r in rows" :key="r.id" class="caseRow" @tap="support('detail',{id:r.id})">
   <view class="flex"><text>{{titles[r.category]}}</text><text class="signal">{{status[r.status]}}</text></view>
   <view class="sub">{{r.description}}</view><view class="muted">{{r.storeName}} · {{time(r.createdAt)}}</view>
  </view>
 </template>
 <template v-else-if="mode==='messages'">
  <view class="flex"><view class="title">我的消息</view><text class="muted" @tap="read()">全部已读</text></view>
  <view v-for="r in rows" :key="r.mid" class="caseRow" @tap="read(r)">
   <view class="flex"><view><text class="unread" v-if="r.unread"/>{{r.title}}</view><text class="muted">{{time(r.stamp)}}</text></view>
   <view class="sub">{{r.content}}</view><view class="signal" v-if="r.taskId">查看进度 ›</view>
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
   <view class="step" v-for="(h,i) in task.history" :key="i"><view class="flex">{{h.action}}<text class="muted">{{time(h.createdAt)}}</text></view><view class="sub">{{h.content}}</view></view>
   <view class="step" v-if="task.resolution&&task.history[task.history.length-1]?.action!=='已办结'">已办结<view class="sub">{{task.resolution}}</view></view>
   <button class="line" v-if="task.status!=='RESOLVED'" @tap="run(refresh)">刷新进度</button>
  </template>
 </template>
 <template v-else>
  <view class="big">{{titles[mode]}}</view>
  <view v-if="sos" class="warning">如有人身危险，请立即拨打 110 或 120。门店消息可能无法即时响应。</view>
  <template v-if="mode==='APPEAL'&&!payment">
   <view class="title">选择申诉交易</view>
   <view class="caseRow" v-for="r in rows" :key="r.id" role="button" @tap="run(()=>selectPayment(r))">
    <view class="flex"><text>{{business(r)}} · {{r.storeName||r.merchantName}}</text><text>{{money(r.amountCent)}} ›</text></view>
    <view class="sub">{{paymentLabel(r.channel)}} · {{time(r.completedAt)}}</view>
    <view class="muted">{{r.paymentNo}}</view>
   </view>
   <view v-if="!busy&&!error&&!rows.length" class="empty">暂无可申诉的收退款记录</view>
   <button v-if="more" class="line" @tap="run(()=>refresh(true))">加载更多</button>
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
  <button v-if="more" class="line" @tap="run(()=>refresh(true))">加载更多</button>
 </template>
</view>
</template>
<style src="./mono.css"></style>
<style scoped>
.service .title{margin:42rpx 0 20rpx}.service .big{margin:18rpx 0 38rpx}
.shortcuts>view{flex:1;display:flex;flex-direction:column;gap:14rpx;padding:32rpx 0;align-items:center;background:var(--panel);border-radius:24rpx;font-size:27rpx}
.caseRow{padding:32rpx 0;border-bottom:1px solid var(--edge);overflow-wrap:anywhere}
.caseRow .sub,.step .sub,.caseRow .muted{margin-top:10rpx}
.service textarea{background:var(--panel);width:100%;height:260rpx;border-radius:24rpx;padding:24rpx;box-sizing:border-box}
.photo{width:200rpx;border-radius:18rpx;margin:22rpx 24rpx 0 0}
.step{margin-left:12rpx;border-left:2rpx solid var(--edge);padding:0 0 42rpx 32rpx;position:relative}
.step:before{content:'';position:absolute;top:12rpx;left:-8rpx;width:14rpx;height:14rpx;border-radius:50%;background:#ff7147}
</style>
