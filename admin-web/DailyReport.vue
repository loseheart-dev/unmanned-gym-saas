<script setup>
import {label,show} from './labels'
defineProps(['record'])
const totals=['netReceiptCent','receiptCent','refundCent','averageOrderReceiptCent']
const groups={
 '收款构成':['bookingReceiptCent','cardReceiptCent','overtimeReceiptCent'],
 '订单':['createdOrderCount','payingOrderCount','noShowOrderCount'],
 '到店客流':['enteredCustomerCount','newCustomerCount','returningCustomerCount','visitCount','usedMinutes'],
 '在场与异常':['openVisitCount','overdueVisitCount','inferredDepartureCount','suspectedIntrusionCount','lowBatteryEventCount']
}
</script>
<template>
<section class="daily">
 <header class="muted"><time>{{record.date}}</time>
  <span v-if="record.paymentChannel">{{show('paymentChannel',record.paymentChannel)}}</span>
  <span v-if="record.updatedAt">更新于 {{show('updatedAt',record.updatedAt)}}</span>
 </header>
 <div class="kpis">
  <div v-for="k in totals" :key="k" class="kpi">
   <span>{{label(k)}}</span><strong class="kpi-value">{{show(k,record[k])}}</strong>
  </div>
 </div>
 <div class="breakdown">
  <section v-for="(keys,title) in groups" :key="title">
   <h2>{{title}}</h2>
   <dl class="facts"><div v-for="k in keys" :key="k"><dt>{{label(k)}}</dt><dd>{{show(k,record[k])}}</dd></div></dl>
  </section>
 </div>
</section>
</template>
<style scoped>
.daily{container-type:inline-size;font-variant-numeric:tabular-nums}
header{display:flex;gap:12px;flex-wrap:wrap;font-size:13px;margin-bottom:8px}
header time{margin-right:auto;color:var(--ink)}
.breakdown{display:grid;grid-template-columns:1fr 1fr;gap:16px;margin-top:16px}
h2{margin:0 0 6px}
.facts>div{padding:10px 0}
.kpi-value{font-size:clamp(22px,3.2cqi,34px);overflow-wrap:anywhere}
@container(max-width:720px){.kpis{grid-template-columns:1fr 1fr;gap:12px}}
@container(max-width:510px){.breakdown{grid-template-columns:1fr}}
</style>
