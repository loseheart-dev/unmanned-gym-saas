<script setup>
import {computed,ref} from 'vue'
import {billRows,filterBills,summarize} from '../history.mjs'
import {money} from '../time.mjs'
import MonoIcon from './MonoIcon.vue'
import RecordFilter from './RecordFilter.vue'
import RecordRow from './RecordRow.vue'
const props=defineProps({items:Array,shops:Array,month:String,merchant:String,busy:Boolean,error:String})
defineEmits(['month','merchant','open','payments'])
const places=computed(()=>props.shops.map(s=>({id:String(s.merchantId),name:s.merchantName})))
const tabs=['全部','收支','卡次','到店'],category=ref('全部')
const rows=computed(()=>billRows(props.items))
const totals=computed(()=>summarize(rows.value))
const filtered=computed(()=>filterBills(rows.value,category.value))
</script>
<template>
  <view class="billing-history">
    <RecordFilter :month="month" :places="places" :selected="merchant" all="全部商家" :disabled="busy"
      @month="$emit('month',$event)" @place="$emit('merchant',$event)"/>
    <view class="bill-heading">
      <text>本月净支出 · 模拟交易</text>
      <view class="transactions" role="button" @tap="$emit('payments')">交易记录 <MonoIcon name="ChevronRight" tone="arrow" :size="15"/></view>
    </view>
    <template v-if="!error&&(!busy||items.length)">
      <view class="bill-total"><text class="bill-currency">{{totals.net<0?'−':''}}¥</text>{{money(Math.abs(totals.net)).slice(1)}}</view>
      <view class="bill-strip">
        <view><text class="bill-metric">到店</text>{{totals.visits}} 次</view>
        <view><text class="bill-metric">{{totals.count>0?'次卡净返还':'次卡净扣减'}}</text>{{Math.abs(totals.count)}} 次</view>
      </view>
      <view class="bill-tabs">
        <view v-for="tab in tabs" :key="tab" class="bill-tab" :class="{selected:category===tab}" role="button"
          :aria-pressed="category===tab" @tap="category=tab">{{tab}}</view>
      </view>
      <RecordRow v-for="(r,i) in filtered" :key="r.key" :first="i===0" :icon="r.visit?'Dumbbell':r.kind==='BOOKING_MOVEMENT'?'Wallet':'CreditCard'"
        :accent="!r.visit" :title="r.title" :subtitle="r.subtitle" :amount="r.note||r.amount" :quiet="!!r.note"
        :highlight="r.netCent<0||r.countDelta>0||!!r.note&&r.note!=='无额外扣款'" link @select="$emit('open',r)"/>
      <view v-if="!filtered.length" class="bill-empty">本月暂无{{category==='全部'?'账单':category}}记录</view>
    </template>
  </view>
</template>
<style scoped>
.bill-heading,.transactions,.bill-strip,.bill-tabs{display:flex;align-items:center}
.bill-heading,.bill-strip{justify-content:space-between}
.bill-heading{color:#bdbdc5;line-height:1.65}
.transactions{font-size:12px;color:#aaaab2;gap:3px;min-height:44px;margin:-12px 0}
.transactions:active,.bill-tab:active{opacity:.55}
.bill-total{font-size:38px;letter-spacing:-1.4px;font-weight:600;margin:1px 0;overflow-wrap:anywhere}
.bill-currency{font-size:21px;margin-right:5px}
.bill-strip{margin-top:17px;padding:13px 15px;background:#1d1d20;border-radius:12px;font-weight:500;gap:8px}
.bill-metric{font-size:12px;color:#aaaab2;font-weight:400;margin-right:5px}
.bill-tabs{gap:24px;margin-top:25px;border-bottom:1px solid #2a2a2f;color:#aaaab2}
.bill-tab{padding:9px 0 12px;border-bottom:2px solid transparent;position:relative}
.bill-tab:after{content:'';position:absolute;inset:0 -9px}
.selected{color:white;border-color:#ff865a}
.bill-empty{text-align:center;color:#aaaab2;margin-top:28px}
</style>
