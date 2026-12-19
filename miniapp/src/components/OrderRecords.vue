<script setup>
import {benefit,cancellation,range} from '../experience.mjs'
import {dateKey} from '../time.mjs'
import {paymentLabel,recordTime,shopName} from '../history.mjs'
import {support} from '../support.mjs'
import RecordRow from './RecordRow.vue'
defineProps({orders:Array,busy:Boolean,error:String,labels:Object})
defineEmits(['refresh','open','resume'])
</script>
<template>
  <view class="order-records">
    <view class="order-tools">
      <text>预约与退款进度</text>
      <view class="order-refresh" role="button" @tap="$emit('refresh')">刷新 ↻</view>
    </view>
    <view class="booking-item" v-for="o in orders" :key="o.id">
      <RecordRow first icon="CalendarDays" :title="shopName(o.storeName)||'预约'"
        :subtitle="dateKey(o.startAt)+'　'+range(o.startAt,o.endAt)"
        :note="benefit(o)+(o.paymentChannel?' · '+paymentLabel(o.paymentChannel):'')"
        :amount="labels[o.status]||'状态待确认'" quiet :highlight="['PENDING_PAYMENT','RESERVED','IN_USE','CANCEL_PENDING'].includes(o.status)"
        link @select="$emit('open',o)"/>
      <view v-if="cancellation(o)" class="order-hint">{{cancellation(o)}}</view>
      <view v-if="o.status==='PENDING_PAYMENT'&&o.payDeadline" class="order-hint">支付截止 {{recordTime(o.payDeadline)}}</view>
      <view class="order-actions">
        <view role="button" @tap="support('FAULT',{orderId:o.id,storeId:o.storeId})">反馈问题</view>
        <view role="button" @tap="$emit('open',o)">预约详情</view>
        <view role="button" class="order-pay" v-if="o.status==='PENDING_PAYMENT'" @tap="$emit('resume',o)">继续支付</view>
      </view>
    </view>
    <view class="order-empty" v-if="!orders.length&&!busy&&!error">暂无预约</view>
  </view>
</template>
<style scoped>
.order-tools,.order-actions{display:flex;align-items:center;justify-content:space-between;gap:18px;font-size:13px;color:#aaaab2}
.booking-item{padding:4px 0 6px;border-top:1px solid #2a2a2f}
.order-actions{justify-content:flex-end;color:#dedee2}
.order-actions>view,.order-refresh{line-height:40px}
.order-actions>view:active,.order-refresh:active{opacity:.55}
.order-actions>view:first-child{margin-right:auto;color:#aaaab2}
.order-actions .order-pay{color:#ff9066;font-weight:500}
.order-hint,.order-empty{color:#aaaab2;font-size:13px}
.order-empty{text-align:center;margin-top:28px}
</style>
