<script setup>
import {ref,computed,onBeforeUnmount} from 'vue'
import {ChevronRight,ChevronLeft,X} from '@lucide/vue'
import {call,route,desk} from './api.js'
import {day,weekday,slot,money,loadLedger,shortName,beijing} from './dashboard.js'
import {show} from './labels.js'
import IssueList from './IssueList.vue'
import Stat from './ReportStat.vue'
const props=defineProps({shop:Function,issues:Array,range:String,id:String,readHours:Function})
const dialog=ref(),title=ref(''),content=ref(),error=ref(''),kind=ref('all')
let serial=0,retry
function close(){
 serial++
 dialog.value?.close()
}
onBeforeUnmount(close)
async function open(label,load){
 const request=++serial
 retry=()=>open(label,load)
 title.value=label;content.value=null;error.value=''
 const el=dialog.value
 if(!el.open)el.showModal()
 el.scrollTop=0
 try{
  const result=await load(()=>request===serial)
  if(request===serial)content.value=result
 }catch(e){if(request===serial)error.value=e.message}
}
function tasks(id=props.id){
 const list=props.issues.filter(t=>!id||String(t.storeId)===id)
 open('待办异常 · '+props.shop(id),()=>({list}))
}
function issue(t){
 open('异常详情',async()=>{
  const {data}=await call(route('review-tasks/{taskId}'),{taskId:t.id})
  const service=['SOS','FAULT','APPEAL'].includes(data.category)
  const extra=service?await desk('support/'+data.id):{}
  return {issue:{...data,...extra},service}
 })
}
function ledger(date,id=props.id){
 kind.value='all'
 open('当日流水',active=>loadLedger(date,id,active))
}
const filtered=computed(()=>content.value.items.filter(r=>kind.value==='all'||kind.value===r.kind))
const task=computed(()=>content.value?.issue)
const dateTime=time=>beijing(time).slice(0,16).replaceAll('-','/').replace('T','　')
function hour(row,h){
 open('小时客流',()=>({row,h,visits:row.entries?.filter(v=>v.hour===h)}))
}
function total(h){
 open('分时到店',async()=>{
  const rows=(await props.readHours()).filter(r=>r.hours[h]!=null)
  return {rows,h,count:rows.reduce((n,r)=>n+r.hours[h],0)}
 })
}
defineExpose({tasks,issue,ledger,hour,total,close})
</script>
<template>
<dialog ref="dialog" aria-labelledby="drawerTitle" @click="e=>{if(e.target===dialog&&e.clientX<dialog.getBoundingClientRect().left)close()}" @cancel="close">
 <div class="between drawer-head"><h2 id="drawerTitle">{{title}}</h2><button class="report-icon" aria-label="关闭" @click="close"><X :size="18"/></button></div>
 <div class="drawer">
  <div v-if="error" class="status-line" role="alert">{{error}}<button @click="retry()">重试</button></div>
  <div v-else-if="!content" class="empty" role="status">加载中…</div>
  <template v-else-if="content.list">
   <IssueList :items="content.list" :shop="shop" @issue="issue"/>
   <div class="footer"><a href="#review-tasks" class="link">异常中心<ChevronRight :size="18"/></a></div>
  </template>
  <template v-else-if="task">
   <div class="between"><span class="accent">{{show('category',task.category)}} · {{task.status==='OPEN'?'待接手':show('status',task.status)}}</span><span class="sub">{{dateTime(task.createdAt).slice(-5)}}</span></div>
   <h3>{{show('summary',task.summary)}}</h3><p>{{task.description||show('evidenceSummary',task.evidenceSummary)}}</p>
   <dl><dt>门店</dt><dd>{{task.storeName||shop(task.storeId)}}</dd><dt>反馈时间</dt><dd>{{dateTime(task.createdAt)}}</dd>
    <dt>会员</dt><dd>{{task.userId||'—'}}</dd><dt>关联预约</dt><dd>{{task.orderNo||task.orderId||'—'}}</dd><dt>接手人</dt><dd>{{task.assignee||task.assigneeId||'暂未分配'}}</dd>
   </dl>
   <template v-if="task.history?.length||task.description&&task.evidenceSummary">
    <h3>现场记录</h3><p v-if="task.evidenceSummary">{{task.evidenceSummary==='source=MEMBER'?'会员上报':show('evidenceSummary',task.evidenceSummary)}}</p>
    <p v-for="(entry,i) in task.history" :key="i">{{entry.actor}} {{entry.content||show('action',entry.action)}}</p>
   </template>
   <div class="between footer"><button class="link" @click="tasks()">全部待办<ChevronRight :size="18"/></button><a class="link" :href="content.service?'#support':'#review-tasks'">异常中心<ChevronRight :size="18"/></a></div>
  </template>
  <template v-else-if="content.items">
   <div class="between"><b>{{shop(content.id)}}</b><span class="sub">{{content.date.replaceAll('-','/')}}　{{weekday(content.date)}}</span></div>
   <section class="stats"><Stat label="净额" :value="money(content.net)" accent :negative="content.net<0"/><Stat label="收款" :value="money(content.gross)"/><Stat label="退款" :value="money(content.refund)"/></section>
   <div class="between"><div class="segment"><button v-for="(text,key) in {all:'全部',RECEIPT:'收款',REFUND:'退款'}" :key="key" :aria-pressed="kind===key" @click="kind=key">{{text}}</button></div><span class="sub">{{filtered.length}} 笔</span></div>
   <div v-for="p in filtered" :key="p.paymentNo" class="entry between">
    <div><b>{{p.category}}{{p.kind==='REFUND'?'退款':'收款'}}</b>　<span class="sub">{{shortName(p.storeName)}}</span><div class="sub">{{beijing(p.completedAt).slice(11,16)}}　{{p.paymentNo}}</div></div>
    <b :class="{neg:p.kind==='REFUND'}">{{p.kind==='REFUND'?money(-p.amountCent):'+'+money(p.amountCent)}}</b>
   </div>
   <div v-if="!filtered.length" class="empty">暂无流水</div>
  </template>
  <template v-else-if="content.row">
   <div class="between"><b>{{shop(id)}}　{{day(content.row.date)}}　{{weekday(content.row.date)}}</b><div class="row">
    <button class="report-icon" v-if="content.h>0" aria-label="上一小时" @click="hour(content.row,content.h-1)"><ChevronLeft :size="18"/></button>{{slot(content.h)}}
    <button class="report-icon" v-if="content.row.hours[content.h+1]!=null" aria-label="下一小时" @click="hour(content.row,content.h+1)"><ChevronRight :size="18"/></button>
   </div></div>
   <div class="value accent" style="margin-top:24px">{{content.row.hours[content.h]}}<small>人次</small></div>
   <div class="footer"><div v-if="!content.row.hours[content.h]" class="empty">该时段无人到店</div>
    <div v-else-if="!content.visits" class="empty">无到店记录查看权限</div>
    <div v-for="v in content.visits" :key="v.id" class="entry between"><span>{{v.time}}</span><span>会员 {{v.user}}</span><span class="sub">{{show('entrySource',v.source)}}</span></div>
   </div>
  </template>
  <template v-else-if="content.rows">
   <div class="between"><b>{{shop(id)}}　{{slot(content.h)}}</b><span class="sub">{{range}}</span></div>
   <div class="value accent">{{content.count}}<small>人次</small></div>
   <component :is="id?'button':'div'" v-for="r in content.rows" :key="r.date" class="wide entry between" @click="id&&hour(r,content.h)"><span>{{day(r.date)}}　{{weekday(r.date)}}</span><span class="row">{{r.hours[content.h]}} 人次<ChevronRight v-if="id" :size="18"/></span></component>
  </template>
 </div>
</dialog>
</template>
