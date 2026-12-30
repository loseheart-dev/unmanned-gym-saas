<script setup>
import {label,show} from './labels'
defineProps(['record'])
const totals=['netReceiptCent','receiptCent','refundCent','averageOrderReceiptCent']
const groups={
 '收款构成':['bookingReceiptCent','cardReceiptCent','overtimeReceiptCent'],
 '订单':['createdOrderCount','payingOrderCount','noShowOrderCount'],
 '到店客流':['enteredCustomerCount','newCustomerCount','returningCustomerCount','noShowCustomerCount','visitCount','usedMinutes'],
 '设备状态':['offlineCount','alarmCount','lowBatteryEventCount'],
 '在场与异常':['openVisitCount','overdueVisitCount','openFailureCount','inferredDepartureCount','suspectedIntrusionCount']
}
</script>
<template>
<section class="daily">
 <header class="muted"><time>{{record.date}}</time><span>模拟交易金额，不计入真实收款</span>
  <span v-if="!record.paymentsByChannel?.length&&record.paymentChannel">{{record.paymentChannel.split(',').map(c=>show('paymentChannel',c)).join('、')}}</span>
  <span v-if="record.updatedAt">更新于 {{show('updatedAt',record.updatedAt)}}</span>
 </header>
 <div class="kpis">
  <div v-for="k in totals" :key="k" class="kpi">
   <span>{{label(k)}}</span><strong class="kpi-value">{{show(k,record[k])}}</strong>
  </div>
 </div>
 <div class="breakdown">
  <section v-if="record.paymentsByChannel?.length">
   <h2>支付方式</h2>
   <table><thead><tr><th>渠道</th><th>收款</th><th>退款</th><th>净收入</th></tr></thead>
    <tbody><tr v-for="item in record.paymentsByChannel" :key="item.channel">
     <td>{{show('paymentChannel',item.channel)}}</td>
     <td v-for="k in ['receiptCent','refundCent','netReceiptCent']" :key="k">{{show(k,item[k])}}</td>
    </tr></tbody>
   </table>
  </section>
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
table{width:100%;white-space:normal;overflow-wrap:anywhere;font-size:14px;border-collapse:collapse}th,td{padding:10px 3px;text-align:right}th{font-weight:400;color:var(--muted)}th:first-child,td:first-child{text-align:left}
h2{margin:0 0 6px}
.facts>div{padding:10px 0}
.kpi-value{font-size:clamp(22px,3.2cqi,34px);overflow-wrap:anywhere}
@container(max-width:720px){.kpis{grid-template-columns:1fr 1fr;gap:12px}}
@container(max-width:510px){.breakdown{grid-template-columns:1fr}}
</style>
