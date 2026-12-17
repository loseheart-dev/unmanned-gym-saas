<script setup>
import {ref,computed,onMounted} from 'vue'
import {ElMessage} from 'element-plus'
import {Download,ShieldCheck} from '@lucide/vue'
import {desk} from './api.js'
import {show} from './labels.js'
const {path}=defineProps({path:String})
const date=n=>new Date(Date.now()+28800000-n*86400000).toISOString().slice(0,10)
const ledger=path==='reconciliation', credit=path.startsWith('merchant/')
const range=ref([date(6),date(0)]),store=ref(0),page=ref(1),data=ref(),score=ref(),busy=ref(false),error=ref(''),exporting=ref(false),kind=ref('')
const money=n=>'¥'+(Number(n)/100).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})
const rate=(x,y)=>y?(100*x/y).toFixed(1)+'%':'—'
const stamp=x=>show('time',/Z$/.test(x)?x:x+'Z')
const receipts=computed(()=>data.value.items.filter(x=>x.kind==='RECEIPT').reduce((n,x)=>n+x.amountCent,0))
const refunds=computed(()=>data.value.items.filter(x=>x.kind==='REFUND').reduce((n,x)=>n+x.amountCent,0))
const hour=h=>String(h).padStart(2,'0')+':00'
const peak=id=>{const p=data.value.hours.find(x=>x.storeId===id);return p?hour(p.hourOfDay)+' – '+hour(p.hourOfDay+1):'—'}
const hours=computed(()=>Array.from({length:24},(_,i)=>data.value.hours.filter(h=>h.hourOfDay===i).reduce((sum,h)=>sum+h.visits,0)))
const statistics=computed(()=>{
 const {cohort:c,repeat:r}=data.value
 return ledger?[['收款',money(receipts.value)],['退款',money(refunds.value)],['净收款',money(receipts.value-refunds.value)],['交易笔数',data.value.items.length]]:
 [['到店会员',c.active+' 人','同一会员跨店去重'],['会员留存率',rate(c.retained,c.previous),'上个等长周期到店 '+c.previous+' 人，本期回访 '+c.retained+' 人'],['复购率',rate(r.repeatBuyers,r.buyers),'本期付费 '+r.buyers+' 人，其中 '+r.repeatBuyers+' 人有至少两笔未全退的预约或购卡'],['再次到店',c.repeatVisits+' 人','本期至少两次到店']]
})
let request=0
async function load(reset=true){
 const current=++request;busy.value=true;error.value=''
 if(reset)page.value=1
 try{
  if(credit)score.value=await desk('merchant/credit')
  const result=await desk(credit?'merchant/credit-events?page='+page.value+(kind.value?'&type='+kind.value:''):path+'?from='+range.value[0]+'&to='+range.value[1]+(store.value?'&storeId='+store.value:''))
  if(current===request)data.value=result
 }catch(e){error.value=e.message;data.value=null}finally{if(current===request)busy.value=false}
}
async function download(){
 exporting.value=true
 try{
  const {default:Excel}=await import('exceljs')
  const book=new Excel.Workbook(),sheet=book.addWorksheet('交易明细',{views:[{state:'frozen',ySplit:1}]})
  sheet.addRow(['交易时间（北京）','门店','业务','业务单号','流水号','原收款流水号','渠道','模拟收款（元）','模拟退款（元）','模拟净额（元）'])
  for(const r of data.value.items){
   const n=r.amountCent/100,pay=r.kind==='RECEIPT'
   sheet.addRow([stamp(r.completedAt),r.storeName,r.category,r.referenceNo,r.paymentNo,r.originalNo,show('channel',r.channel),pay?n:0,pay?0:n,pay?n:-n])
  }
  sheet.autoFilter='A1:J1'
  sheet.columns.forEach((col,i)=>{col.width=[25,20,16,34,34,34,24,20,20,20][i];if(i>6)col.numFmt='#,##0.00'})
  const totals=book.addWorksheet('对账汇总')
  totals.addRows([['起止日期',...range.value],['交易笔数',data.value.items.length],['收款（元）',receipts.value/100],['退款（元）',refunds.value/100],['净额（元）',(receipts.value-refunds.value)/100]])
  totals.addRow(['统计口径','模拟交易，不计入真实收款'])
  totals.addRow(['渠道','模拟收款（元）','模拟退款（元）','模拟净额（元）'])
  for(const channel of new Set(data.value.items.map(r=>r.channel))){
   const rows=data.value.items.filter(r=>r.channel===channel)
   const sum=kind=>rows.reduce((n,r)=>n+(r.kind===kind?r.amountCent:0),0)/100
   totals.addRow([show('channel',channel),sum('RECEIPT'),sum('REFUND'),sum('RECEIPT')-sum('REFUND')])
  }
  totals.columns.forEach(c=>c.width=32)
  for(const ws of [sheet,totals])ws.getRow(1).eachCell(cell=>{cell.font={bold:true,color:{argb:'FFFFFFFF'}};cell.fill={type:'pattern',pattern:'solid',fgColor:{argb:'FF1C1C21'}}})
  const a=document.createElement('a')
  a.href=URL.createObjectURL(new Blob([await book.xlsx.writeBuffer()],{type:'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'}))
  a.download='模拟交易对账_'+range.value.join('_')+'.xlsx';a.click();setTimeout(()=>URL.revokeObjectURL(a.href),5000)
 }catch(e){ElMessage.error(e.message)}finally{exporting.value=false}
}
onMounted(load)
</script>
<template>
<section class="workspace" v-loading="busy">
<p v-if="!credit" class="muted">模拟交易金额，含免扣款和模拟余额，不计入真实收款。</p>
<div v-if="!credit" class="opbar">
<div class="bar"><el-date-picker type="daterange" v-model="range" value-format="YYYY-MM-DD" range-separator="至" :clearable="false" @change="load()"/>
<el-select v-model="store" style="width:165px" @change="load()"><el-option label="全部门店" :value="0"/><el-option v-for="s in data?.stores" :key="s.id" :label="s.name" :value="s.id"/></el-select></div>
<el-button v-if="ledger" type="primary" :disabled="busy||!data?.items.length" :loading="exporting" @click="download"><Download :size="15"/> 导出 Excel</el-button>
</div>
<p role="alert" v-if="error">{{error}} <button @click="load()">重试</button></p>
<template v-if="data">
<template v-if="credit">
<div class="credit-score" v-if="path==='merchant/credit'"><ShieldCheck :size="42"/><div>商家信用分 <strong>{{score.score}} <small>/ 100</small></strong></div>
<div>{{({GOOD:'信用良好',FAIR:'需关注',POOR:'需改善'})[score.grade]}}<p class="muted">商家主动取消已确认预约，每单扣 2 分。会员自行取消不扣分。</p></div></div>
<div class="opbar"><h2>信用变动</h2><el-radio-group v-model="kind" @change="load()"><el-radio-button value="">全部</el-radio-button><el-radio-button value="MERCHANT_CANCELLATION">商家取消</el-radio-button><el-radio-button value="REVERSAL">冲正</el-radio-button></el-radio-group></div>
<el-table :data="data.items" empty-text="暂无信用变动"><el-table-column label="入账时间"><template #default="{row}">{{stamp(row.occurredAt)}}</template></el-table-column><el-table-column label="预约单号" prop="orderNo"/><el-table-column label="原因" prop="reason"/><el-table-column label="分值" align="right"><template #default="{row}"><b class="signal">{{row.scoreDelta>0?'+':''}}{{row.scoreDelta}}</b></template></el-table-column></el-table>
<el-pagination v-if="data.total>20" layout="prev,pager,next" :total="data.total" :page-size="20" v-model:current-page="page" @current-change="load(false)"/>
</template>
<template v-else>
<div class="metrics23"><div v-for="[name,value,info] in statistics" :key="name"><span>{{name}}</span><strong>{{value}}</strong><small v-if="info">{{info}}</small></div></div>
<template v-if="ledger">
<el-table :data="data.items.slice((page-1)*20,page*20)" empty-text="所选日期暂无收退款">
<el-table-column label="交易时间" width="184"><template #default="{row}">{{stamp(row.completedAt)}}</template></el-table-column>
<el-table-column prop="storeName" label="门店"/><el-table-column label="业务" prop="category"/>
<el-table-column prop="paymentNo" label="流水号 / 业务单号" min-width="255"><template #default="{row}">{{row.paymentNo}}<div class="muted">{{row.referenceNo}}</div></template></el-table-column>
<el-table-column label="支付渠道"><template #default="{row}">{{show('channel',row.channel)}}</template></el-table-column>
<el-table-column label="收支" align="right" min-width="120"><template #default="{row}"><span :class="{signal:row.kind==='REFUND'}">{{row.kind==='REFUND'?'退 −':'收 +'}}{{money(row.amountCent)}}</span></template></el-table-column>
</el-table>
<el-pagination layout="total,prev,pager,next" :total="data.items.length" :page-size="20" v-model:current-page="page"/>
</template>
<template v-else>
<h2>门店对比</h2>
<el-table :data="data.comparison"><el-table-column label="门店" prop="name"/><el-table-column label="到店人次" prop="visits"/><el-table-column label="到店会员" prop="people"/>
<el-table-column label="预约利用率" min-width="165"><template #default="{row}">{{rate(row.reserved,row.capacity)}} <small class="muted">{{row.reserved}} / {{row.capacity}}</small><el-progress :percentage="row.capacity?Math.min(100,row.reserved/row.capacity*100):0" :show-text="false" :stroke-width="4" color="var(--signal)"/></template></el-table-column>
<el-table-column label="入场高峰" min-width="128"><template #default="{row}">{{peak(row.id)}}</template></el-table-column><el-table-column label="门店净收款" align="right"><template #default="{row}">{{money(row.netCent)}}</template></el-table-column></el-table>
<div class="hours23"><h2>分时到店 <span class="muted">{{Math.max(...hours)?'峰值 '+Math.max(...hours)+' 人次':'暂无到店记录'}}</span></h2>
<div><el-tooltip v-for="(v,i) in hours" :key="i" :content="hour(i)+' · '+v+' 人次'"><span><i :class="{hot:v&&v===Math.max(...hours)}" :style="{height:Math.max(2,v/Math.max(1,...hours)*110)+'px'}"/>{{String(i).padStart(2,'0')}}</span></el-tooltip></div></div>
<template v-if="data.showCards"><h2>卡产品销售 <span class="muted">全店通用</span></h2><el-table :data="data.cards" empty-text="所选日期暂无售卡记录"><el-table-column label="卡产品" prop="name"/><el-table-column label="售出" prop="sales"/><el-table-column label="退款笔数" prop="refunds"/><el-table-column label="净收款" align="right"><template #default="{row}">{{money(row.netCent)}}</template></el-table-column></el-table></template>
</template></template></template></section>
</template>
