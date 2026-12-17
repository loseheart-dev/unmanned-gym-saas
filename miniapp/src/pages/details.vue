<script setup>
import {support} from '../support.mjs'
function appeal(x){
 const context=x.kind==='VISIT'?{visitId:x.id}:x.kind==='CARD_PURCHASE'?{memberCardId:x.id}:{paymentId:x.id}
 support('APPEAL',context)
}
import ConfirmSheet from '../components/ConfirmSheet.vue'
import { ref, computed } from 'vue'
import { onLoad, onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { request, token } from '../api'
import { dateKey, money, stamp } from '../time.mjs'
import { collect, summarize, kinds, paymentLabel } from '../history.mjs'

const titles={history:'消费账单',relations:'商家与信用',credit:'信用记录',faces:'历史授权',face:'授权详情',versions:'结算修订',payment:'收退款详情',product:'会员卡介绍'}
const states={ACTIVE:'已生效',PENDING:'处理中',SUCCEEDED:'已成功',FAILED:'失败',DELETED:'已删除',DELETE_PENDING:'删除中',REVOKING:'撤销中',EXPIRED:'已过期',REVOKED:'已撤销',ON_SALE:'在售'}
const page=ref(''), id=ref(''), merchant=ref(''), month=ref(dateKey().slice(0,7))
const items=ref([]), data=ref({}), shops=ref([]), busy=ref(false), error=ref('')
const totals=computed(()=>summarize(items.value))
const names=computed(()=>['全部商家',...shops.value.map(x=>x.merchantName)])
const selected=computed(()=>shops.value.find(x=>x.merchantId===merchant.value)?.merchantName||'全部商家')
const list=path=>collect(request,path)
const sheet=ref()
const confirm=(...args)=>sheet.value.ask(...args)
function open(p,i,m=''){
  uni.navigateTo({url:'/pages/details?p='+p+'&id='+encodeURIComponent(i)+'&merchant='+encodeURIComponent(m)})
}
async function run(fn){
  if(busy.value) return
  busy.value=true
  error.value=''
  try{await fn()}catch(e){
    if(!token()) uni.reLaunch({url:'/pages/index'})
    else if(!e.errMsg?.includes('cancel')) error.value=e.message||e.errMsg||'操作失败'
  }finally{busy.value=false}
}
async function refresh(){
  const p=page.value, key=encodeURIComponent(id.value)
  items.value=[]
  if(p==='faces') items.value=await list('/face-profiles')
  if(['history','relations'].includes(p)){
    shops.value=await list('/merchant-relations')
    if(p==='history'){
      const history=await list('/me/billing-history?month='+month.value+(merchant.value?'&merchantId='+merchant.value:''))
      items.value=history.map(x=>({...x,key:x.kind+'-'+x.id}))
    }
  }
  if(p==='credit'){
    data.value=await request('/merchants/'+key+'/relationship')
    items.value=await list('/merchants/'+key+'/credit-events')
  }
  if(p==='versions') items.value=await list('/visits/'+key+'/settlement/revisions')
  if(p==='payment') data.value=await request('/payments/'+key)
  if(p==='product') data.value=await request('/merchants/'+merchant.value+'/card-products/'+key)
  if(p==='face') data.value=await request('/face-profiles/'+key)
}
function filter(field,e){
  if(busy.value) return
  if(field==='month') month.value=e.detail.value
  else merchant.value=shops.value[Number(e.detail.value)-1]?.merchantId||''
  run(refresh)
}
function remove(){
  run(async()=>{
    if(!await confirm('撤销并删除','将撤销该商家的历史授权并申请删除人脸数据。','撤销并删除')) return
    data.value=await request('/face-profiles/'+id.value,{},'DELETE')
    uni.showToast({title:'已提交'})
  })
}
function choose(){
  const event=getCurrentPages()
  const origin=event[event.length-1].getOpenerEventChannel()
  origin.emit('choose',data.value)
  uni.navigateBack()
}
onLoad(q=>{
  page.value=q.p==='policy'?'faces':q.p
  id.value=q.id||''
  merchant.value=q.merchant||''
  uni.setNavigationBarTitle({title:titles[page.value]})
})
onShow(()=>{if(page.value)run(refresh)})
onPullDownRefresh(()=>run(refresh).finally(()=>uni.stopPullDownRefresh()))
</script>

<template>
<view class="shell">
  <view class="loading" v-if="busy"/>
  <view class="warning" v-if="error" @tap="run(refresh)">{{error}} · 重试</view>
  <template v-if="page==='history'">
    <view class="flex">
      <picker mode="date" fields="month" :value="month" :end="dateKey().slice(0,7)" @change="filter('month',$event)">{{month}} ▾</picker>
      <picker :range="names" @change="filter('merchant',$event)">{{selected}} ▾</picker>
    </view>
    <view class="rule"/>
    <view class="cap">本月模拟净支出</view>
    <view class="big">{{money(totals.net)}}</view>
    <view class="sub">到店 {{totals.visits}} 次　·　卡次数变动 {{totals.count}}</view>
    <view class="row" v-for="x in items" :key="x.key">
      <view>{{kinds[x.kind]||'交易'}} {{x.storeName||''}}<view class="muted">{{stamp(x.occurredAt)}}</view></view>
      <text class="signal" v-if="['VISIT','BOOKING_MOVEMENT','CARD_PURCHASE','CARD_REFUND'].includes(x.kind)" @tap="appeal(x)">申诉</text>
      <text>{{x.kind==='CARD_USE' ?(x.countDelta?x.countDelta+' 次':'权益变动'):money(x.netCent)}}</text>
    </view>
  </template>
  <template v-if="page==='relations'">
    <view class="title">我的商家</view>
    <view v-for="s in shops" :key="s.merchantId" class="row" @tap="open('credit',s.merchantId)">
      <view>{{s.merchantName}}<view class="muted">{{s.blocked?'已限制':'信用 '+s.creditScore+' 分'}} · 待缴 {{money(s.outstandingCent)}}</view></view>
      <text>›</text>
    </view>
    <view v-if="!shops.length&&!busy" class="empty">暂无关联商家</view>
  </template>
  <template v-if="page==='credit'">
    <view class="cap">{{data.merchantName}} · 信用分</view>
    <view class="hero">{{data.creditScore??'—'}}</view>
    <view class="warning" v-if="data.blocked">该商家已限制预约</view>
    <view v-if="data.bookingRestrictedUntil">限制截止 {{stamp(data.bookingRestrictedUntil)}}</view>
    <view class="row">待缴金额 {{money(data.outstandingCent)}}</view>
    <view class="title">变动明细</view>
    <view class="row" v-for="x in items" :key="x.id">
      <view>{{x.reason}}<view class="muted">{{stamp(x.occurredAt)}} {{x.reversalOfId?'· 已冲正':''}}</view></view>
      <text>{{x.scoreDelta>0?'+':''}}{{x.scoreDelta}}</text>
    </view>
  </template>
  <template v-if="page==='faces'">
    <view class="row" v-for="x in items" :key="x.id" @tap="open('face',x.id)">
      <view>商家 {{x.merchantId}} · {{states[x.status]||x.status}}<view class="muted">{{stamp(x.consentAt)}}</view></view> ›
    </view>
  </template>
  <template v-if="page==='face'&&data.id">
    <view class="title">{{states[data.status]||data.status}}</view>
    <view class="row">商家编号 {{data.merchantId}}</view>
    <view class="row">授权版本 {{data.consentVersion}}</view>
    <view class="row">授权时间 {{stamp(data.consentAt)}}</view>
    <view class="row">有效期至 {{stamp(data.expiresAt)}}</view>
    <view class="row" v-if="data.deletedAt">删除时间 {{stamp(data.deletedAt)}}</view>
    <button v-if="data.status==='ACTIVE'" class="line" @tap="remove">撤销并删除</button>
  </template>
  <template v-if="page==='versions'">
    <view class="title">账单调整记录</view>
    <view class="block" v-for="x in items" :key="x.id">
      <view class="flex">版本 {{x.version}} <text>{{money(x.totalDueCent)}}</text></view>
      <view class="sub">{{x.reason}}</view>
      <view class="muted">{{stamp(x.createdAt)}}</view>
    </view>
  </template>
  <template v-if="page==='payment'&&data.id">
    <view class="cap">{{data.kind==='REFUND'?'退款':'支付'}} · {{states[data.status]||data.status}}</view>
    <view class="hero">{{money(data.amountCent)}}</view>
    <view class="row">渠道 {{paymentLabel(data.channel)}}</view>
    <view class="row">完成时间 {{stamp(data.completedAt)}}</view>
    <view v-if="data.status==='SUCCEEDED'&&data.amountCent>0" class="row" @tap="support('APPEAL',{paymentId:data.id})">费用申诉 <text>›</text></view>
    <view class="block">流水号<view class="sub">{{data.paymentNo}}</view></view>
    <view v-if="data.orderId" class="row">预约编号 {{data.orderId}}</view>
    <view v-if="data.memberCardId" class="row">会员卡编号 {{data.memberCardId}}</view>
  </template>
  <template v-if="page==='product'&&data.id">
    <view class="cap">{{states[data.status]||data.status}}</view>
    <view class="title">{{data.name}}</view>
    <view class="big">{{money(data.priceCent)}}</view>
    <view class="row">有效期 {{data.validDays}} 天</view>
    <view class="row">权益 {{data.cardType==='MONTH_CARD'||data.totalCount==null?'月卡':data.totalCount+' 次'}}</view>
    <button :disabled="data.status!=='ON_SALE'" @tap="choose">选择这张卡</button>
  </template>
  <view v-if="!busy&&!error&&!items.length&&['history','versions','credit','faces'].includes(page)" class="empty">暂无记录</view>
  <ConfirmSheet ref="sheet"/>
</view>
</template>
<style src="./mono.css"></style>
