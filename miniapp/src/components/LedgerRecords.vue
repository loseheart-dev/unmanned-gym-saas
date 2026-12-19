<script setup>
import {computed} from 'vue'
import {ledgerLabel} from '../dashboard.mjs'
import {paymentTitle,paymentLabel,recordTime,signedCount,signedMoney} from '../history.mjs'
import RecordRow from './RecordRow.vue'
const props=defineProps({rows:Array,source:String,card:Object,busy:Boolean,error:String})
defineEmits(['payment','order'])
const records=computed(()=>props.rows.map(r=>{
  const payment=props.source==='/payments',wallet=props.source==='/wallet/ledger'
  const title=payment?paymentTitle(r):wallet?r.reason||({BOOKING_DEBIT:'预约扣款',BOOKING_REFUND:'预约退款'})[r.kind]||'余额变动':ledgerLabel(r)
  const time=recordTime(r.completedAt||r.createdAt)
  const state=({PENDING:'处理中',FAILED:'失败'})[r.status]
  const amount=payment?signedMoney(r.kind==='REFUND'?r.amountCent:-r.amountCent):wallet?signedMoney(r.deltaCent)
    :props.card.cardType!=='MONTH_CARD'&&r.countDelta?signedCount(r.countDelta):''
  return {id:r.id,title,amount,subtitle:time+(state?' · '+state:''),
    note:r.channel?paymentLabel(r.channel):'',highlight:amount.startsWith('+'),
    icon:payment?'ReceiptText':wallet?'Wallet':'CreditCard',
    paymentId:payment?r.id:r.paymentRecordId,orderId:r.orderId}
}))
</script>
<template>
  <view class="record-ledger">
    <RecordRow v-for="(r,i) in records" :key="r.id" :first="i===0" :icon="r.icon" :title="r.title"
      :subtitle="r.subtitle" :note="r.note" :amount="r.amount" :highlight="r.highlight" :link="!!(r.paymentId||r.orderId)"
      @select="r.paymentId?$emit('payment',r.paymentId):$emit('order',r.orderId)"/>
    <view class="ledger-empty" v-if="!rows.length&&!busy&&!error">暂无记录</view>
  </view>
</template>
<style scoped>
.ledger-empty{margin-top:28px;text-align:center;color:#aaaab2}
</style>
