<script setup>
import MonoHeader from '../components/MonoHeader.vue'
import MonoIcon from '../components/MonoIcon.vue'
import MemberLink from '../components/MemberLink.vue'
import {openScreen} from '../navigation.mjs'
import {support} from '../support.mjs'
import BillingHistory from '../components/BillingHistory.vue'
import RecordRow from '../components/RecordRow.vue'
import {ledgerLabel} from '../dashboard.mjs'
import ConfirmSheet from '../components/ConfirmSheet.vue'
import { ref, computed } from 'vue'
import { onLoad, onShow, onPullDownRefresh } from '@dcloudio/uni-app'
import { request, token } from '../api'
import { dateKey, money, stamp, hm } from '../time.mjs'
import { collect, findCardUse, paymentLabel, paymentTitle, recordTime, signedCount } from '../history.mjs'

const titles={history:'消费账单',usage:'卡次详情',relations:'商家与信用',credit:'信用记录',faces:'历史授权',face:'授权详情',versions:'结算修订',payment:'交易详情',product:'会员卡介绍'}
const states={ACTIVE:'已生效',PENDING:'处理中',SUCCEEDED:'已成功',FAILED:'失败',DELETED:'已删除',DELETE_PENDING:'删除中',REVOKING:'撤销中',EXPIRED:'已过期',REVOKED:'已撤销',ON_SALE:'在售'}
const page=ref(''), id=ref(''), merchant=ref(''), month=ref(dateKey().slice(0,7))
const items=ref([]), data=ref({}), shops=ref([]), busy=ref(false), error=ref('')
const relatedCard=ref()
const paymentName=computed(()=>paymentTitle(data.value))
const paymentStatus=computed(()=>{
  const p=data.value
  return p.status==='SUCCEEDED'?(p.kind==='REFUND'?'退款成功':'支付成功'):states[p.status]||p.status
})
function copyNumber(){
  uni.setClipboardData({data:data.value.paymentNo,fail:()=>uni.showToast({title:'请长按流水号复制',icon:'none'})})
}
const list=path=>collect(request,path)
const sheet=ref()
const confirm=(...args)=>sheet.value.ask(...args)
function open(p,i,m=''){
  uni.navigateTo({url:'/pages/details?p='+p+'&id='+encodeURIComponent(i)+'&merchant='+encodeURIComponent(m)})
}
function openBill(row){
  if(row.kind==='VISIT')return openScreen('bill',{visit:{id:row.id}})
  if(row.kind==='CARD_USE')return open('usage',row.id,row.merchantId)
  if(row.kind==='CARD_PURCHASE')return openScreen('card',{card:{id:row.id}})
  open('payment',row.id)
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
  if(p==='usage')data.value=await findCardUse(list,id.value,merchant.value)
  if(p==='faces') items.value=await list('/face-profiles')
  if(p==='relations')shops.value=await list('/merchant-relations')
  if(p==='history'){
    const path='/me/billing-history?month='+month.value+(merchant.value?'&merchantId='+encodeURIComponent(merchant.value):'')
    const [relations,history]=await Promise.all([list('/merchant-relations'),list(path)])
    shops.value=relations
    items.value=history
  }
  if(p==='credit'){
    data.value=await request('/merchants/'+key+'/relationship')
    items.value=await list('/merchants/'+key+'/credit-events')
  }
  if(p==='versions') items.value=await list('/visits/'+key+'/settlement/revisions')
  if(p==='payment'){
    const payment=await request('/payments/'+key)
    data.value=payment
    relatedCard.value=null
    if(payment.memberCardId){
      // 卡片名称是附加信息，历史卡不可读时仍展示原交易和申诉入口。
      relatedCard.value=await request('/member-cards/'+payment.memberCardId).catch(()=>null)
    }
  }
  if(p==='product') data.value=await request('/merchants/'+merchant.value+'/card-products/'+key)
  if(p==='face') data.value=await request('/face-profiles/'+key)
}
function filter(name,value){
  const field=name==='month'?month:merchant
  if(busy.value||field.value===value)return
  field.value=value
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
  <MonoHeader :title="titles[page]"/>
  <view class="loading" v-if="busy"/>
  <view class="warning" v-if="error" @tap="run(refresh)">{{error}} · 重试</view>
  <BillingHistory v-if="page==='history'" :items="items" :shops="shops" :month="month" :merchant="merchant" :busy="busy" :error="error"
    @month="filter('month',$event)" @merchant="filter('merchant',$event)" @open="openBill" @payments="openScreen('ledger',{source:'/payments'})"/>
  <template v-if="page==='usage'&&data.row">
    <view class="receipt">
      <view class="badge"><MonoIcon name="CreditCard" tone="accent"/></view>
      <view class="receipt-name">{{ledgerLabel(data.row)}}</view>
      <view class="amount">{{signedCount(data.row.countDelta)}}</view>
      <view class="receipt-status">{{recordTime(data.row.createdAt,true)}}</view>
    </view>
    <view class="divider">
      <MemberLink icon="CreditCard" :title="data.card.productSnapshot?.name||data.card.productName||'会员卡'" @select="openScreen('card',{card:data.card})"/>
      <MemberLink v-if="data.row.orderId" icon="CalendarDays" title="关联预约" :value="data.row.orderId" @select="openScreen('reservation',{order:{id:data.row.orderId}})"/>
      <view class="meta"><text>流水号</text><view>{{data.row.id}}</view></view>
      <view v-if="data.row.reversalOfId" class="meta"><text>原流水号</text><view>{{data.row.reversalOfId}}</view></view>
      <view v-if="data.row.reason" class="meta"><text>变动原因</text><view>{{data.row.reason}}</view></view>
    </view>
  </template>
  <template v-if="page==='relations'">
    <view class="title">我的商家</view>
    <RecordRow v-for="(s,i) in shops" :key="s.merchantId" :first="i===0" icon="ShieldCheck" :title="s.merchantName"
      :subtitle="(s.blocked?'已限制':'信用 '+s.creditScore+' 分')+' · 待缴 '+money(s.outstandingCent)" link @select="open('credit',s.merchantId)"/>
    <view v-if="!shops.length&&!busy" class="empty">暂无关联商家</view>
  </template>
  <template v-if="page==='credit'">
    <view class="cap">{{data.merchantName}} · 信用分</view>
    <view class="hero">{{data.creditScore??'—'}}</view>
    <view class="warning" v-if="data.blocked">该商家已限制预约</view>
    <view v-if="data.bookingRestrictedUntil">限制截止 {{stamp(data.bookingRestrictedUntil)}}</view>
    <view class="row">待缴金额 {{money(data.outstandingCent)}}</view>
    <view class="title">变动明细</view>
    <RecordRow v-for="(x,i) in items" :key="x.id" :first="i===0" icon="ShieldCheck" :title="x.reason||'信用变动'"
      :subtitle="recordTime(x.occurredAt)+(x.reversalOfId?' · 已冲正':'')" :amount="(x.scoreDelta>0?'+':'')+x.scoreDelta" :highlight="x.scoreDelta<0"/>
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
    <view class="receipt">
      <view class="badge"><MonoIcon name="CreditCard" tone="accent" :size="21"/></view>
      <view class="receipt-name">{{paymentName}}</view>
      <view class="amount"><text class="currency">¥</text>{{money(data.amountCent).slice(1)}}</view>
      <view class="receipt-status"><view class="signal"><MonoIcon v-if="data.status==='SUCCEEDED'" name="Check" tone="accent" :size="15"/> {{paymentStatus}}</view><text v-if="data.channel==='MOCK'||data.channel==='WALLET'">模拟交易，未实际扣款</text></view>
    </view>
    <view class="divider">
      <view class="meta"><text>支付方式</text><view>{{data.channel==='MOCK'?'模拟支付':paymentLabel(data.channel)}}</view></view>
      <view class="meta"><text>完成时间</text><view>{{data.completedAt?dateKey(data.completedAt)+'　'+hm(data.completedAt):'—'}}</view></view>
      <view class="meta"><text>流水号</text><view class="serial"><text selectable>{{data.paymentNo||'—'}}</text><view v-if="data.paymentNo" class="copy" role="button" aria-label="复制流水号" @tap="copyNumber"><MonoIcon name="Copy" tone="accent" :size="16"/></view></view></view>
    </view>
    <view class="divider" v-if="data.memberCardId||data.orderId||data.visitId||(data.status==='SUCCEEDED'&&data.amountCent>0)">
      <MemberLink v-if="data.memberCardId" icon="CreditCard" :title="relatedCard?.productSnapshot?.name||relatedCard?.productName||'会员卡 '+data.memberCardId" @select="openScreen('card',{card:{id:data.memberCardId}})"/>
      <MemberLink v-if="data.orderId" icon="CalendarDays" title="关联预约" :value="data.orderId" @select="openScreen('reservation',{order:{id:data.orderId}})"/>
      <MemberLink v-if="data.visitId" icon="Dumbbell" title="关联训练" @select="openScreen('bill',{visit:{id:data.visitId}})"/>
      <MemberLink v-if="data.status==='SUCCEEDED'&&data.amountCent>0" icon="CircleHelp" title="费用申诉" @select="support('APPEAL',{paymentId:data.id})"/>
    </view>
  </template>
  <template v-if="page==='product'&&data.id">
    <view class="cap">{{states[data.status]||data.status}}</view>
    <view class="title">{{data.name}}</view>
    <view class="big">{{money(data.priceCent)}}</view>
    <view class="row">有效期 {{data.validDays}} 天</view>
    <view class="row">权益 {{data.cardType==='MONTH_CARD'||data.totalCount==null?'月卡':data.totalCount+' 次'}}</view>
    <button :disabled="data.status!=='ON_SALE'" @tap="choose">选择这张卡</button>
  </template>
  <view v-if="!busy&&!error&&!items.length&&['versions','credit','faces'].includes(page)" class="empty">暂无记录</view>
  <ConfirmSheet ref="sheet"/>
</view>
</template>
<style src="./mono.css"></style>
