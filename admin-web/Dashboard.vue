<script setup>
import ColumnBands from './ColumnBands.vue'
import RecordTable from './RecordTable.vue'
import {ref,computed,inject,watch,nextTick,onBeforeUnmount,onMounted,shallowRef} from 'vue'
import {Store,ChevronRight,ChevronDown,CalendarDays,Wallet,Activity,Users,ListChecks,Info,Moon,Sun,Bell} from '@lucide/vue'
import {route} from './api.js'
import {icons} from './icons.js'
import {beijing,day,weekday,dates,slot,pad,shortName,rate,money,sum,peak,limit,loadReport,pendingIssues,hourly} from './dashboard.js'
import SignOut from './SignOut.vue'
import Stat from './ReportStat.vue'
import RevenuePlot from './RevenuePlot.vue'
import IssueList from './IssueList.vue'
import ReportDrawer from './ReportDrawer.vue'
import './dashboard.css'

const props=defineProps({page:String,tabs:Array,nav:Array,urgent:Number})
defineEmits(['leave'])
const light=defineModel('light'),store=defineModel('store'),period=defineModel('period')
const {allowed,user,stores,ticketTitles}=inject('ctx')
const canOpen=allowed(route('reconciliation'))&&allowed(route('payments')),canVisit=allowed(route('visits')),canReview=allowed(route('review-tasks'))
const overview=computed(()=>props.page==='dashboard'),traffic=computed(()=>props.page==='reports/traffic')
// 工单首页只补充标题，待办列表来自全部未完成的复核任务。
const tasks=shallowRef([]),loadingIssues=ref(false)
const issues=computed(()=>tasks.value.map(t=>({...t,note:ticketTitles.value.get(String(t.id))||t.evidenceSummary?.match(/(?:^|; )note=([^;]+)/)?.[1]})))
const report=shallowRef(),drawer=ref(),error=ref(''),issueError=ref(''),compare=ref(true),shops=ref([])
const today=ref(beijing().slice(0,10)),days=computed(()=>dates(today.value,period.value)),prior=computed(()=>dates(today.value,period.value,period.value))
const range=list=>day(list[0])+' – '+day(list.at(-1))
const fullDate=computed(()=>Number(today.value.slice(5,7))+' 月 '+Number(today.value.slice(8))+' 日　'+weekday(today.value))
const shop=id=>id?shortName(shops.value.find(s=>String(s.id)===String(id))?.name||'门店 '+id):'全部门店'
const shopCapacity=id=>stores.value.find(s=>String(s.id)===id)?.capacity
const capacity=computed(()=>{
 const values=report.value.rows.map(s=>shopCapacity(s.id))
 return values.every(Number.isFinite)?values.reduce((a,b)=>a+b,0):null
})
const a=computed(()=>report.value?.current),b=computed(()=>report.value?.previous)
const now=computed(()=>report.value?.trend?.at(-1)),yesterday=computed(()=>report.value?.trend?.at(-2))
const totals=list=>({net:sum(list,'netReceiptCent'),gross:sum(list,'receiptCent'),refund:sum(list,'refundCent'),paid:sum(list,'payingOrderCount')})
const thisPeriod=computed(()=>totals(report.value.trend)),lastPeriod=computed(()=>totals(report.value.past))
const sos=computed(()=>issues.value.filter(r=>r.category==='SOS').length)
const best=computed(()=>report.value.times.reduce((x,y)=>x.visits>=y.visits?x:y))
const maxHour=computed(()=>Math.max(1,...a.value.hours))
const peakSlot=hours=>peak(hours)<0?'—':slot(peak(hours))
const palette=['#26262a','#392b28','#57352b','#79402d','#a94e2e','#d46538','#fb8555','#ffad81']
const maxCell=computed(()=>Math.max(1,...report.value.times.flatMap(r=>r.hours)))
function color(n){
 const k=Math.ceil(n*7/maxCell.value)
 return {'--color':palette[k],color:k>=5?'#150d09':k===0?'#8d8d98':'#fff'}
}
const tip=ref(),lines=ref([])
function hideTip(){lines.value=[]}
async function showTip(e){
 const target=e.target.closest('[data-tip]')
 if(!target)return hideTip()
 lines.value=target.dataset.tip.split('|')
 const rect=target.getBoundingClientRect(),x=e.clientX||rect.left+rect.width/2,y=e.clientY||rect.top
 await nextTick()
 if(!tip.value)return
 tip.value.style.left=Math.max(8,Math.min(innerWidth-tip.value.offsetWidth-8,x+13))+'px'
 tip.value.style.top=(y-tip.value.offsetHeight>18?y-tip.value.offsetHeight-10:y+15)+'px'
}
function go(path,id=store.value){
 location.hash=path
 store.value=id
}
const ledger=(date,id=store.value)=>{if(canOpen)drawer.value.ledger(date,id)}
function showTasks(id=store.value){
 if(!canReview||loadingIssues.value)return
 const list=issues.value.filter(t=>!id||String(t.storeId)===id)
 if(id&&list.length===1)drawer.value.issue(list[0])
 else drawer.value.tasks(id)
}

let sequence=0,timer,schedule,history
function readHours(){
 if(report.value.times)return report.value.times
 if(!history){
  const run=sequence
  history=hourly(days.value,store.value,a.value,canVisit,schedule,beijing()).catch(e=>{if(run===sequence)history=null;throw e})
 }
 return history
}
async function load(){
 const run=++sequence,page=props.page,id=store.value
 const active=()=>run===sequence
 schedule=limit(active)
 history=null
 drawer.value?.close()
 hideTip()
 report.value=null;tasks.value=[];error.value='';issueError.value=''
 today.value=beijing().slice(0,10)
 const requests=loadReport({page,id,days:days.value,prior:prior.value,canVisit,schedule})
 if(overview.value&&canReview){
  loadingIssues.value=true
  pendingIssues(id,schedule).then(list=>{
   if(active())tasks.value=list
  }).catch(e=>{if(active())issueError.value=e.message})
    .finally(()=>{if(active())loadingIssues.value=false})
 }
 try{
  const result=await requests
  if(!active())return
  shops.value=result.shops
  report.value=result
 }catch(e){if(active())error.value=e.message}
}
watch(()=>[props.page,period.value,store.value],()=>{
 report.value=null;sequence++
 clearTimeout(timer)
 document.title=props.tabs.find(([p])=>p===props.page)[1]+' · MONO 商家后台'
 window.scrollTo(0,0)
 timer=setTimeout(load,0)
},{immediate:true})
onMounted(()=>window.addEventListener('scroll',hideTip,true))
onBeforeUnmount(()=>{
 sequence++
 clearTimeout(timer)
 window.removeEventListener('scroll',hideTip,true)
 document.title='MONO · 商家后台'
})
</script>
<template>
<div class="operations" :class="{'light-mode':light}" @pointermove="showTip" @pointerleave="hideTip" @focusin="showTip" @focusout="hideTip" @keydown.esc="hideTip" @click="hideTip">
 <aside aria-label="主导航">
  <a href="#dashboard" class="brand wide"><i/>MONO<small>商家后台</small></a>
  <a v-for="g in nav" :key="g.key" class="nav" :class="{on:g.key==='overview'}" :href="'#'+g.tabs[0][0]" :aria-current="g.key==='overview'?'page':null" :aria-label="g.name" :title="g.name">
   <component :is="icons[g.key]" :size="18" :stroke-width="1.7"/>{{g.name}}<em v-if="g.key==='tasks'&&overview&&report?.summary.openReviewCount">{{report.summary.openReviewCount}}</em>
  </a>
 </aside>
 <main>
  <header class="report-header"><h1>概览</h1><div class="row loose">
   <a v-if="urgent" class="urgency" href="#support"><Bell :size="15"/>现场求助 {{urgent}}</a>
   <span class="report-status">模拟交易　{{today.replaceAll('-','.')}}</span>
   <div class="row">
    <button class="theme" :aria-label="light?'切换深色':'切换浅色'" @click="light=!light"><component :is="light?Moon:Sun" :size="17"/></button>
    <a href="#me" class="row"><span class="avatar">{{user.username?.slice(0,1).toUpperCase()}}</span>{{user.username}}<span class="sub">{{user.role==='ADMIN'?'管理员':'员工'}}</span></a>
    <SignOut @confirm="$emit('leave')"/>
   </div>
  </div></header>
  <div class="container">
   <nav class="report-tabs" aria-label="概览"><a v-for="[path,name] in tabs" :key="path" :href="'#'+path" class="tab" :aria-current="path===page?'page':null" @click="page===path&&load()">{{name}}</a></nav>
   <div class="tool">
    <div class="row loose">
     <label class="select"><Store :size="18"/><select v-model="store" aria-label="门店">
      <option value="">{{traffic?'选择门店':'全部门店'}}</option>
      <option v-for="s in (shops.length?shops:stores)" :key="s.id" :value="String(s.id)">{{shortName(s.name)}}</option>
     </select><ChevronDown :size="18"/></label>
     <div class="row range"><CalendarDays :size="18"/><template v-if="overview">{{fullDate}}</template><template v-else><span>{{range(days)}}</span><span class="dim">对比　{{range(prior)}}</span></template></div>
    </div>
    <button v-if="overview&&report" class="sub plain" aria-label="刷新运营概览" @click="load">截至 {{beijing(report.summary.asOf).slice(11,16)}}</button>
    <div v-if="!overview" class="segment"><button v-for="n in [7,14,30]" :key="n" :aria-pressed="period===n" @click="period=n">近 {{n}} 天</button></div>
   </div>
   <div v-if="error" role="alert" class="panel status-line">{{error}}<button @click="load">重试</button></div>
   <div v-else-if="!report" role="status" class="empty">加载中…</div>
   <div v-else class="stack">
    <template v-if="overview">
     <section class="stats">
      <Stat label="今日净额" :icon="Wallet" :action="canOpen" :arrow="canOpen" :value="money(now.netReceiptCent)" :negative="now.netReceiptCent<0" accent :note="'昨日 '+money(yesterday.netReceiptCent)" :current="now.netReceiptCent" :previous="yesterday.netReceiptCent" @click="ledger(today)"/>
      <Stat label="当前在场" :icon="Activity" action :value="report.summary.confirmedInStoreCount" :unit="capacity==null?'人':'/ '+capacity+' 人'" :note="report.summary.unknownOccupancyStoreCount?report.summary.unknownOccupancyStoreCount+' 家门店在场未知':'在场率 '+rate(report.summary.confirmedInStoreCount,capacity)" @click="go('reports/occupancy')"/>
      <Stat label="今日到店" :icon="Users" action :value="a.visits" unit="人次" :note="'昨日 '+b.visits+' 人次'" @click="go('reports/traffic')"/>
      <Stat label="待办异常" :icon="ListChecks" :action="canReview&&!issueError&&!loadingIssues" :arrow="canReview" :value="report.summary.openReviewCount" unit="项" :note="sos?sos+' 项现场求助':report.summary.openReviewCount?'待处理或处理中':'暂无待办'" @click="!issueError&&showTasks()"/>
     </section>
     <div class="split">
      <RevenuePlot :rows="report.trend" :can-open="canOpen" @open="ledger"/>
      <section class="panel tasks">
       <div class="between"><h2>待处理异常</h2><button v-if="canReview&&!issueError&&!loadingIssues" class="link" @click="drawer.tasks()">异常中心<ChevronRight :size="18"/></button></div>
       <div v-if="!canReview" class="empty">无异常详情查看权限</div>
       <div v-else-if="loadingIssues" class="empty" role="status">加载中…</div>
       <div v-else-if="issueError" role="alert" class="status-line">{{issueError}}<button @click="load">重试</button></div>
       <template v-else>
        <IssueList :shop="shop" :items="issues.slice(0,3)" @issue="drawer.issue($event)"/>
        <template v-if="store&&issues.length===1"><div class="issue-context">{{issues[0].note||issues[0].summary}}</div><button class="link" @click="drawer.issue(issues[0])">查看详情<ChevronRight :size="18"/></button></template>
        <button v-else-if="issues.length>3" class="link" @click="drawer.tasks()">查看全部 {{issues.length}} 项<ChevronRight :size="18"/></button>
       </template>
      </section>
     </div>
     <section class="panel table-panel">
      <div class="between"><h2>今日门店运营</h2><a href="#reports/insights" class="link">经营分析<ChevronRight :size="18"/></a></div>
      <RecordTable plain :rows="report.rows" :columns="{store:'门店',occupancy:'在场 / 容量',visits:'到店人次',receiptCent:'收款',refundCent:'退款',netReceiptCent:'净额',openReviewCount:'待办'}"
       :widths="{store:142,occupancy:146,openReviewCount:74}" empty-text="暂无门店">
       <template #store="{row:r}"><button class="row tight shopname plain" @click="store=r.id">{{shop(r.id)}}<ChevronRight :size="18"/></button></template>
       <template #occupancy="{row:r}"><div class="row align-end"><span v-if="shopCapacity(r.id)" class="meter"><i :style="{width:Math.min(100,r.confirmedInStoreCount/shopCapacity(r.id)*100)+'%'}"/></span>{{r.unknownOccupancyStoreCount?'未知':r.confirmedInStoreCount}} <span class="dim">/ {{shopCapacity(r.id)??'—'}}</span></div></template>
       <template #receiptCent="{row:r}">{{money(r.receiptCent)}}</template>
       <template #refundCent="{row:r}">{{money(r.refundCent)}}</template>
       <template #netReceiptCent="{row:r}"><button :disabled="!canOpen" :class="{plain:canOpen,neg:r.netReceiptCent<0}" @click="ledger(today,r.id)">{{money(r.netReceiptCent)}}</button></template>
       <template #openReviewCount="{row:r}"><button v-if="canReview&&r.openReviewCount&&!issueError&&!loadingIssues" class="link accent" @click="showTasks(r.id)">{{r.openReviewCount}} 项<ChevronRight :size="18"/></button><template v-else>{{r.openReviewCount}} 项</template></template>
      </RecordTable>
     </section>
    </template>
    <template v-else-if="page==='reports/insights'">
     <section class="stats">
      <Stat label="到店会员" tip="同一会员在所选周期内多次到店或跨店到访，只计 1 人。" :value="a.cohort.active" unit="人" accent :note="'上期 '+a.cohort.previous+' 人'" :current="a.cohort.active" :previous="a.cohort.previous"/>
      <Stat label="会员留存率" tip="上期到店会员中，本期再次到店的会员占比。" :value="rate(a.cohort.retained,a.cohort.previous)" :note="'上期 '+a.cohort.previous+' 人，回访 '+a.cohort.retained+' 人'"/>
      <Stat label="复购率" tip="本期付费会员中，至少有两笔未全退预约或购卡的会员占比。" :value="rate(a.repeat.repeatBuyers,a.repeat.buyers)" :note="'付费 '+a.repeat.buyers+' 人，复购 '+a.repeat.repeatBuyers+' 人'"/>
      <Stat label="再次到店" tip="本期内至少到店两次的会员人数。" :value="a.cohort.repeatVisits" unit="人" :note="'上期 '+b.cohort.repeatVisits+' 人'"/>
     </section>
     <section class="panel table-panel">
      <div class="between"><h2>{{store?'门店表现':'门店对比'}}</h2><a href="#reports/trends" class="link">营收趋势<ChevronRight :size="18"/></a></div>
      <RecordTable plain :rows="report.rows" :columns="{store:'门店',visits:'到店人次',people:'到店会员',reserved:'预约利用率',peak:'入场高峰',netCent:'净收款'}"
       :widths="{store:142,reserved:170,peak:108}" empty-text="暂无门店">
       <template #heading-reserved>预约利用率 <span class="info" role="img" tabindex="0" aria-label="已预约名额占开放时段总名额的比例" data-tip="已预约名额占开放时段总名额的比例。"><Info :size="18"/></span></template>
       <template #store="{row:r}"><button class="row tight shopname plain" @click="store=r.id">{{shop(r.id)}}<ChevronRight :size="18"/></button></template>
       <template #reserved="{row:r}"><div class="row align-end"><span class="meter"><i :style="{width:r.capacity?rate(Math.min(r.reserved,r.capacity),r.capacity):'0%'}"/></span>{{rate(r.reserved,r.capacity)}}</div></template>
       <template #peak="{row:r}"><button class="plain" @click="go('reports/traffic',r.id)">{{peakSlot(r.hours)}}</button></template>
       <template #netCent="{row:r}"><button class="plain" :class="{neg:r.netCent<0}" @click="go('reports/trends',r.id)">{{money(r.netCent)}}</button></template>
      </RecordTable>
     </section>
     <section class="panel">
      <div class="between"><h2>分时到店</h2><div class="row loose"><span v-if="a.peak>=0" class="sub">高峰 {{slot(a.peak)}}　{{a.hours[a.peak]}} 人次</span><a href="#reports/traffic" class="link">分时客流<ChevronRight :size="18"/></a></div></div>
      <div class="hour-bars"><button v-for="(n,h) in a.hours" :key="h" :class="{peak:h===a.peak}" :data-tip="slot(h)+' · '+n+' 人次'" :aria-label="slot(h)+' · '+n+' 人次'" @click="drawer.total(h)"><i :style="{height:Math.max(2,95*n/maxHour)+'px'}"/>{{pad(h)}}</button></div>
     </section>
     <details v-if="a.showCards&&a.cards.length" class="panel table-panel card-sales"><summary>会员卡销售</summary>
      <RecordTable plain :rows="a.cards" :columns="{name:'卡产品',sales:'售出',refunds:'退款',netCent:'净收款'}">
       <template #netCent="{row:c}">{{money(c.netCent)}}</template>
      </RecordTable>
     </details>
    </template>
    <template v-else-if="page==='reports/trends'">
     <section class="stats">
      <Stat label="净额" tip="模拟收款扣除本期退款，不计入真实收款。全店通用会员卡仅计入全部门店。" :value="money(thisPeriod.net)" accent :negative="thisPeriod.net<0" :note="'上期 '+money(lastPeriod.net)" :current="thisPeriod.net" :previous="lastPeriod.net"/>
      <Stat label="收款" :value="money(thisPeriod.gross)" :note="'上期 '+money(lastPeriod.gross)"/>
      <Stat label="退款" :value="money(thisPeriod.refund)" :note="'上期 '+money(lastPeriod.refund)"/>
      <Stat label="付款订单" :value="thisPeriod.paid" unit="笔" :note="'上期 '+lastPeriod.paid+' 笔'"/>
     </section>
     <RevenuePlot :rows="report.trend" :past="report.past" :can-open="canOpen" v-model:compare="compare" @open="ledger"/>
     <section class="panel table-panel">
      <div class="between"><h2>每日明细</h2><span class="sub">单位　元</span></div>
      <RecordTable plain :rows="report.trend.slice().reverse()" :columns="{date:'日期',receiptCent:'收款',refundCent:'退款',netReceiptCent:'净额',payingOrderCount:'付款订单',visitCount:'到店人次',...(canOpen&&{rowAction:'操作'})}"
       :widths="{rowAction:72}">
       <template #date="{row:r}"><button :disabled="!canOpen" :class="{plain:canOpen}" @click="ledger(r.date)">{{day(r.date)}} <span class="dim">{{weekday(r.date)}}</span></button></template>
       <template #receiptCent="{row:r}">{{money(r.receiptCent)}}</template>
       <template #refundCent="{row:r}">{{money(r.refundCent)}}</template>
       <template #netReceiptCent="{row:r}"><button :disabled="!canOpen" :class="{plain:canOpen}" @click="ledger(r.date)"><b :class="{neg:r.netReceiptCent<0}">{{money(r.netReceiptCent)}}</b></button></template>
       <template #rowAction="{row:r}"><button class="link" @click="ledger(r.date)">流水<ChevronRight :size="18"/></button></template>
      </RecordTable>
     </section>
    </template>
    <section v-else-if="!store" class="panel">
     <div class="between"><h2>选择门店查看分时客流</h2><span class="sub">近 {{period}} 天</span></div>
     <button v-for="s in report.rows" :key="s.id" class="pick wide" @click="store=s.id"><span class="row"><Store :size="18"/>{{shop(s.id)}}</span><span>到店 {{s.visits}} 人次</span><span class="sub">高峰 {{peakSlot(s.hours)}}</span><ChevronRight :size="18"/></button>
     <div v-if="!report.rows.length" class="empty">暂无门店</div>
    </section>
    <template v-else>
     <section class="stats">
      <Stat label="到店人次" :value="a.visits" unit="人次" accent :note="'上期 '+b.visits+' 人次'" :current="a.visits" :previous="b.visits"/>
      <Stat label="日均到店" :value="(a.visits/period).toFixed(1)" unit="人次" :note="'上期 '+(b.visits/period).toFixed(1)+' 人次'"/>
      <Stat label="最忙时段" :action="a.peak>=0" :value="a.peak>=0?pad(a.peak)+':00':'—'" :note="a.peak>=0?'至 '+pad(a.peak+1)+':00，累计 '+a.hours[a.peak]+' 人次':'暂无到店记录'" @click="a.peak>=0&&drawer.total(a.peak)"/>
      <Stat label="单日最高" :value="best.visits" unit="人次" :note="best.visits?day(best.date)+'　'+weekday(best.date):'—'"/>
     </section>
     <section class="panel">
      <div class="between"><h2>分时到店热力图</h2><div class="row tight scale"><small>少</small><i v-for="c in palette" :style="{'--color':c}" :key="c"/><small>多</small></div></div>
      <ColumnBands class="heatwrap" :count="24" :heading="80" :cell="29" v-slot="{start,end}">
      <div class="heat" :style="{'--hours':end-start}">
       <span>日期</span><span v-for="n in end-start" :key="n">{{pad(start+n-1)}}</span>
       <template v-for="r in report.times" :key="r.date">
        <div>{{day(r.date)}}<small>{{weekday(r.date)}}</small></div>
        <template v-for="(n,h) in r.hours.slice(start,end)" :key="h+start">
         <span v-if="n==null" class="missing" data-tip="尚未到达该时段" aria-label="未到时段">—</span>
         <button v-else class="cell" :style="color(n)" :data-tip="day(r.date)+'　'+slot(h+start)+'|到店 '+n+' 人次'" :aria-label="day(r.date)+' '+slot(h+start)+' 到店 '+n+' 人次'" @click="drawer.hour(r,h+start)">{{n}}</button>
        </template>
       </template>
      </div></ColumnBands>
      <div class="between footer"><span class="sub">每格为一小时到店人次　　— 未到时段</span><button v-if="a.peak>=0" class="link" @click="drawer.total(a.peak)">查看高峰时段<ChevronRight :size="18"/></button></div>
     </section>
    </template>
   </div>
  </div>
 </main>
 <ReportDrawer ref="drawer" :id="store" :shop="shop" :issues="issues" :range="range(days)" :read-hours="readHours"/>
 <div ref="tip" id="tip" role="tooltip" :hidden="!lines.length"><div v-for="(line,i) in lines" :key="i" :class="{sub:i}">{{line}}</div></div>
</div>
</template>
