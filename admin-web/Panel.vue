<script setup>
import ReferenceNo from './ReferenceNo.vue'
import RecordTable from './RecordTable.vue'
import {computed,ref,inject,onMounted,onBeforeUnmount,nextTick} from 'vue'
import {CircleCheck, RefreshCw, Search, Wallet, Activity, Store, ListChecks} from '@lucide/vue'
import {ElMessage} from 'element-plus'
import routes from './routes.json'
import {call,route,uid,readPanel} from './api'
import DailyReport from './DailyReport.vue'
import {columnsFor} from './columns.js'
import {label,show} from './labels'
import Heatmap from './Heatmap.vue'
import Field from './Field.vue'
import Handoff from './Handoff.vue'
import Actions from './Actions.vue'
import Permissions from './Permissions.vue'
import {changes} from './permissions.js'
import {drawerTitle,applicable,caption} from './detail.js'
import StoreDevices from './StoreDevices.vue'
import {batteryDevices,lowBattery,uploadPhoto} from './storeDevices.js'
import Details from './Details.vue'
const metrics={todayNetReceiptCent:Wallet,confirmedInStoreCount:Activity,storeCount:Store,openReviewCount:ListChecks}
const reviewing=ref(false),backButton=ref()
const {allowed,stores,refreshStores,user,studioEnabled,viewDevices}=inject('ctx')
const props=defineProps({op:Object,ids:{type:Object,default:()=>({})}})
const op=props.op,p=op.p
const inventory=p==='devices'||p==='stores'
const chinaDate=(days=0)=>new Date(Date.now()+28800000-days*86400000).toISOString().slice(0,10)
const query=ref({date:chinaDate(),startDate:chinaDate(6),endDate:chinaDate(),page:1,pageSize:20,...props.ids})
const filters=op.params.filter(f=>f.in==='query'&&!['page','pageSize'].includes(f.name)||f.in==='path'&&!props.ids[f.name])
if(p==='review-tasks'){
 query.value.status='OPEN'
}
const paged=op.params.some(f=>f.name==='page')
const result=ref(),error=ref(''),loading=ref(false),trend=ref([]),pending=ref([]),trendError=ref('')
const record=computed(()=>result.value?.data)
const rows=computed(()=>record.value?.items||record.value?.buckets||(Array.isArray(record.value)?record.value:null))
const columns=computed(()=>({
 ...Object.fromEntries(columnsFor(p,rows.value).map(k=>[k,k==='evidenceSummary'?'异常情况':label(k)])),
 rowAction:'操作'
}))
const taskNote=row=>row.evidenceSummary?.match(/(?:^|; )note=(.*?)(?=; [a-zA-Z]+=|$)/)?.[1]||show('summary',row.summary)
const occupancy=ref(), heatError=ref(''), taskError=ref('')
const cellValue=(k,row)=>{
 if(row.cardType==='MONTH_CARD'&&['remainingCount','totalCount'].includes(k))return '—'
 if(p==='staff'&&k==='permissions')return row.role==='ADMIN'?'全部权限':(row.permissions?.length||0)+' 项'
 if(p==='staff'&&k==='status'&&row.status==='ACTIVE')return '已启用'
 if(k==='storeId')return storeName(row[k])
 if(k==='evidenceSummary')return taskNote(row)
 if(k==='status'&&p==='review-tasks'&&row[k]==='OPEN')return '待处理'
 if(k==='inStoreVisitId')return row[k]?'在场':'—'
 return show(k,row[k])
}
const storeName=id=>!id?'未关联门店':stores.value.find(s=>s.id===id)?.name||('门店 '+id)
const max=computed(()=>Math.max(1,...trend.value.map(x=>Math.abs(x.netReceiptCent||0))))
const child=ref(),focus=ref(),childIds=ref({}),drawer=ref(false)
const action=ref(),dialog=ref(false),values=ref({}),saving=ref(false),problem=ref(''),receipt=ref(),preview=ref()
let key,tag,previous
const context=ref({})
const editRules=computed(()=>action.value?.p.endsWith('/rule-preview'))
const applyRules=route('stores/{storeId}/rules','put')
const advancedNames=['noShowPenalty','noShowLimit','inactivityMinutes','quietSeconds','lightOffDelaySeconds']
const advanced=computed(()=>action.value?.fields.filter(f=>advancedNames.includes(f.name))||[])
const shownFields=computed(()=>action.value?.fields.filter(f=>!advancedNames.includes(f.name)&&
 !(f.name==='expectedUpdatedAt'&&values.value.expectedUpdatedAt)&&
 !(action.value.p.endsWith('/departure-confirmation')&&['expectedSettlementVersion','visitId'].includes(f.name)&&values.value[f.name]!=null))||[])
const base=p.split('/')[0]
const detail=routes.find(o=>o.m==='get'&&o.p.startsWith(p+'/{')&&o.p.endsWith('}')&&allowed(o))
const integration=route('integrations/ezviz/{accountRef}/status')
const candidates=routes.filter(o=>!o.p.endsWith('/handoff')&&o.m!=='delete'&&allowed(o)&&!(o.p===p&&o.m===op.m)&&(
 (o.p===p&&o.m!=='get')||o.p.startsWith(p+'/video/')||
 (o.p.startsWith(p+'/')&&!o.p.slice(p.length+1).includes('/')&&!o.p.endsWith('}')&&
 !['merchant/credit','merchant/credit-events'].includes(o.p))))
const links=computed(()=>{
 const available=candidates.filter(o=>o!==applyRules&&applicable(o,record.value))
 if(p!=='review-tasks/{taskId}')return available
 const priority=o=>o.p.endsWith('/processing')?0:o.p.endsWith('/resolution')?1:2
 return available.sort((a,b)=>priority(a)-priority(b))
})
const isDetails=computed(()=>record.value&&!rows.value&&!filters.length&&!['dashboard','reports/daily'].includes(p))
const accessEdit=computed(()=>action.value?.fields.some(f=>f.name==='permissions'))
const difference=computed(()=>changes(record.value,values.value))
const self=computed(()=>p==='staff/{staffId}'&&record.value?.id===user.value.id)
const roleCatalog=ref(false)
const permissionOptions=route('staff','post').fields.find(f=>f.name==='permissions').options
const draftGrants=ref([])
function selectRole(role){
 if(values.value.role==='OPERATOR')draftGrants.value=values.value.permissions
 values.value.role=role
 values.value.permissions=role==='ADMIN'?[]:draftGrants.value
}
const related={'customers/{userId}/orders':'orders/{orderId}','customers/{userId}/visits':'visits/{visitId}',settlements:'visits/{visitId}/settlement','settlement-revisions':'visits/{visitId}/settlement'}
function missing(fields,obj){
 return fields.find(f=>f.r&& !f.type?.includes('null') && (obj[f.name]==null||obj[f.name]===''))
}
let sequence=0
onBeforeUnmount(()=>{sequence++})
function filterInventory(changes){
 if(changes)Object.assign(query.value,changes)
 load(!!changes)
}
async function loadInventory(run){
 const q={...query.value}
 if(user.value.demo){
  const {data}=await call(op,q)
  const items=data.items.filter(r=>(!q.deviceType||q.deviceType===r.deviceType)&&
   (!q.onlineStatus||q.onlineStatus===r.onlineStatus)&&(!q.low||lowBattery(r)))
  return {data:{items,total:items.length}}
 }
 const items=await batteryDevices(q,()=>run===sequence)
 return {data:{total:items.length,items:items.slice((q.page-1)*q.pageSize,q.page*q.pageSize)}}
}
const updating=ref(false),loadingTrend=ref(false),loadingTasks=ref(false),loadingHeat=ref(false)
async function loadWidget(run,path,params,target,failure,busy,items=true){
 const source=route(path)
 if(!allowed(source))return
 failure.value=''
 busy.value=true
 target.value=items?[]:null
 function apply(res){
  if(run!==sequence)return
  target.value=items?res.data?.items||[]:res.data
  busy.value=false
 }
 try{apply(await readPanel(source,params,apply))}
 catch(e){
  if(run===sequence){failure.value=e.message;target.value=items?[]:null}
 }finally{if(run===sequence)busy.value=false}
}
async function load(reset=false){
 const run=++sequence
 if(reset)query.value.page=1
 const miss=missing(filters,query.value)
 updating.value=false
 if(miss){error.value='请选择或填写'+label(miss.name);result.value=null;loading.value=false;return}
 loading.value=true;error.value=''
 // 概览模块互不依赖，局部故障或慢报表不阻塞主指标。
 const main=inventory&&(query.value.low||user.value.demo)?loadInventory(run):readPanel(op,query.value,saved=>{
  if(run!==sequence)return
  result.value=saved;loading.value=false;updating.value=true
 })
 if(p==='dashboard'){
  const {storeId}=query.value
  loadWidget(run,'reports/trends',{storeId,startDate:chinaDate(6),endDate:chinaDate()},trend,trendError,loadingTrend)
  loadWidget(run,'review-tasks',{page:1,pageSize:5,status:'OPEN'},pending,taskError,loadingTasks)
  loadWidget(run,'reports/occupancy',{storeId,date:chinaDate(),page:1,pageSize:6},occupancy,heatError,loadingHeat,false)
 }
 try{
  const res=await main
  if(run!==sequence)return
  result.value=res
  if(p==='stores'){
   // 完整的无筛选结果可直接更新全店计数，筛选和分页结果不能代替全店快照。
   const {items,total}=res.data
   const complete=!query.value.status&&query.value.page===1&&items.length===Number(total)
   refreshStores(complete?items:undefined)
  }
 }catch(e){if(run===sequence){error.value=e.message;result.value=null}}
 finally{if(run===sequence){loading.value=false;updating.value=false}}
}
onMounted(()=>{if(!missing(filters,query.value))load()})
function open(o,ids=props.ids,row){
 child.value=o;childIds.value=ids;focus.value=row;drawer.value=true
}
function inspectTask(r){
 const target=route('review-tasks/{taskId}')
 if(allowed(target))open(target,{taskId:r.id},r)
 else open(null,{},r)
}
function inspect(row){
 const next=detail||route(related[p])
 if(next&&allowed(next)){
 const name=next.params.find(f=>f.in==='path').name
 open(next,{...props.ids,[name]:row[name]??row.id},row)
 }else open(null,props.ids,row)
}
function start(o,row=record.value,ids=props.ids){
 if(o.m==='get'){open(o,ids);return}
 if(o.p==='stores/{storeId}/images'){
  const patch=route('stores/{storeId}','patch')
  if(!allowed(o)||!allowed(patch))return
  o={...patch,photoOnly:true,title:row.images?.length?'更换封面':'上传照片',fields:patch.fields.filter(f=>['images','reason'].includes(f.name))}
 }
 if(o.p==='devices'&&o.m==='post'&&!studioEnabled.value){
  o={...o,fields:o.fields.map(f=>f.name==='provider'?{...f,e:['EZVIZ']}:f)}
 }
 context.value=ids;tag=row?.etag||result.value?.etag
 reviewing.value=false;preview.value=null;action.value=o;problem.value='';key=uid();previous=null
 const init={}
 for(const f of o.fields){
 const n=f.name
 if(f.default!=null)init[n]=row?.[n]??f.default
 if(f.type==='array')init[n]=[]
 if(['name','model','address','description','longitude','latitude','images','capacity','cardType','priceCent','totalCount','permissions','role','openTime','closeTime','endsNextDay','is24h','slotPriceCent','overtimePriceCent','overtimeCapCent','defaultEntryDeviceId'].includes(n)&&row?.[n]!=null)init[n]=JSON.parse(JSON.stringify(row[n]))
 if(base==='review-tasks'&&['visitId','orderId','snapshotId'].includes(n)&&row?.[n])init[n]=row[n]
 if(n==='expectedUpdatedAt')init[n]=row?.updatedAt
 if(n==='expectedVersion')init[n]=row?.version
 if(n==='expectedSettlementVersion')init[n]=row?.settlementVersion
 if(n==='confirmedExitAt'&&row?.suggestedExitAt){
  const at=Date.parse(row.suggestedExitAt)
  if(Number.isFinite(at))init[n]=new Date(at+28800000).toISOString().slice(0,23)+'+08:00'
 }
 if(n==='date')init[n]=query.value.date
 if(n==='storeId')init[n]=query.value.storeId
 }
 if(o.p==='devices'&&!studioEnabled.value)init.provider='EZVIZ'
 if(o.p==='staff')init.role='OPERATOR'
 draftGrants.value=init.permissions||[]
 values.value=init;dialog.value=true
}
function summaryValue(k,x){
 if(x instanceof File)return x.name
 if(k==='storeId')return storeName(x)
 if(k==='images'&&x.length){
  const cover=x[0] instanceof File?x[0].name:'照片 '+(record.value.images.indexOf(x[0])+1)
  return show(k,x)+' · 封面 '+cover
 }
 return show(k,x)
}
const summary=computed(()=>{
 const editing=p==='staff/{staffId}'
 const entries=Object.entries({...(editing?{username:record.value.username}:context.value),...values.value})
  .filter(([k,x])=>k!=='expectedUpdatedAt'&&!/password/i.test(k)&&x!=null&&x!==''&&!(accessEdit.value&&k==='permissions'))
  .map(([k,x])=>[label(k),summaryValue(k,x)])
 if(accessEdit.value){
  const {added,removed}=difference.value
  if(editing&&record.value.role!==values.value.role){
   const role=entries.find(([key])=>key===label('role'))
   role[1]=show('role',record.value.role)+' → '+role[1]
  }
  if(values.value.role==='ADMIN')entries.push(['授权范围','全部业务权限及管理员专属操作'])
  else if(added.length)entries.push([editing?'新增权限':'业务权限',added])
  else if(!values.value.permissions.length)entries.push(['业务权限','未分配'])
  if(removed.length)entries.push(['收回权限',removed])
 }
 return entries
})
async function submit(){
 if(saving.value)return
 const o=action.value,v=values.value
 if(o.photoOnly&&JSON.stringify(v.images)===JSON.stringify(record.value.images||[])){
  problem.value=v.images.length?'请先选择新封面或调整照片':'请先选择照片'
  return
 }
 const miss=missing(o.fields,v)
 if(miss){problem.value='请填写'+label(miss.name);return}
 problem.value=''
 if(accessEdit.value&&o.m==='patch'&&record.value.role===v.role&&!difference.value.added.length&&!difference.value.removed.length){
  problem.value='角色和权限没有变化';return
 }
 if(base==='staff'&&v.status===record.value?.status&&o.m==='put'){problem.value='账号状态没有变化';return}
 if(base==='staff'&&!v.reason?.trim()){problem.value='请填写操作原因';return}
 if(!reviewing.value){
  if(editRules.value){
   saving.value=true
   try{
    preview.value=(await call(o,{...context.value,...v},uid(),tag)).data
    if(!preview.value.canApply){
     problem.value=preview.value.conflicts?.some(c=>c.reason==='CAPACITY_BELOW_COMMITTED')
      ?'容量低于已预约人数，请增加容量。':'已有预约与新时段冲突，请保留已预约的时段。'
     return
    }
   }catch(e){problem.value=e.message;return}
   finally{saving.value=false}
  }
  reviewing.value=true
  await nextTick()
  backButton.value?.$el.focus()
  return
 }
 saving.value=true
 try{
 const data={...context.value,...v}
 const photoIndex=v.images?.findIndex(image=>image instanceof File)??-1
 if(photoIndex>=0){
  data.images=v.images.filter(image=>!(image instanceof File))
  if(o.m==='patch')data.images.splice(photoIndex,0,await uploadPhoto(data.storeId,v.images[photoIndex]))
 }
 const fingerprint=JSON.stringify(data,(_,x)=>x instanceof File?[x.name,x.size,x.lastModified]:x)
 if(previous&&previous!==fingerprint)key=uid()
 previous=fingerprint
 if(editRules.value)data.previewHash=preview.value.previewHash
 let res=await call(editRules.value?applyRules:o,data,key,tag)
 // 上传需要门店编号。创建成功后只补交封面，失败时不允许重复创建。
 if(o.p==='stores'&&o.m==='post'&&photoIndex>=0){
  try{
   const storeId=res.data.id
   const image=await uploadPhoto(storeId,v.images[photoIndex])
   res=await call(route('stores/{storeId}','patch'),{storeId,images:[image],reason:v.reason},uid(),res.etag)
  }catch(e){
   dialog.value=false
   ElMessage.warning('门店已创建，封面未保存。请在门店详情重试。'+e.message)
   await load(true)
   return
  }
 }
 dialog.value=false
 if(o.p==='me/password'||self.value){location.reload();return}
 ElMessage.success(res.accepted?'已受理，请查询最终状态':'提交成功')
 if(!editRules.value&&res.data&&Object.keys(res.data).length)receipt.value=base==='devices'&&record.value?.provider?{provider:record.value.provider,...res.data}:res.data
 if(base==='stores'&&p!=='stores')refreshStores()
 if(o.m==='delete'){result.value=null;return}
 await load()
 }catch(e){if(e instanceof Error)problem.value=e.message}
 finally{saving.value=false}
}
</script>
<template>
<section class="screen" v-loading="loading" :aria-busy="loading||updating">
<p class="muted" v-if="['reports/trends','payments','settlements','settlement-revisions'].includes(p)">模拟交易金额，含免扣款和模拟余额，不计入真实收款。</p>
<StoreDevices v-if="inventory" :query="query" :resource="p" :rows="rows" :busy="loading||updating" @filter="filterInventory" @inspect="inspect">
 <Actions :links="links" @start="start"/>
</StoreDevices>
<form v-else-if="!isDetails" class="bar filters" :class="{compact:p==='dashboard'}" @submit.prevent="load(true)">
<Field v-for="f in filters" :key="f.name" :f="f" :resource="p" :stores="stores" v-model="query[f.name]"/>
<el-button native-type="submit" :disabled="loading" :loading="updating"><component :is="filters.length?Search:RefreshCw" :size="15"/>{{filters.length?'查询':'刷新'}}</el-button>
<el-button v-if="p==='staff'" @click="roleCatalog=true">角色权限</el-button>
<Actions :links="links" @start="start"/>
</form>
<el-alert v-if="error" :title="error" type="error" :closable="false"><button @click="load()">重新加载 ↻</button></el-alert>
<template v-if="record">
<template v-if="p==='dashboard'">
<div class="kpis"><div v-for="(icon,k) in metrics" class="kpi" :key="k"><span>{{label(k)}}<component :is="icon" :size="16" :stroke-width="1.7"/></span><strong class="kpi-value">{{show(k,record[k])}}</strong></div></div>
<p class="muted updated"><span v-if="record.unknownOccupancyStoreCount">人数未知门店 {{record.unknownOccupancyStoreCount}}　·　</span>更新于 {{show('asOf',record.asOf)}}</p>
<section v-if="allowed(route('review-tasks'))" class="inbox">
<h2>待处理异常 <small>全部门店</small><a href="#review-tasks">异常中心</a></h2>
<p v-if="loadingTasks" role="status" class="muted">正在加载待办…</p>
<p v-else-if="taskError" role="alert">{{taskError}}</p>
<button class="task" v-for="r in pending" :key="r.id" @click="inspectTask(r)">
<strong>{{show('category',r.category)}}</strong><span>{{storeName(r.storeId)}}</span>
<span>{{taskNote(r)}}</span><time>{{show('createdAt',r.createdAt)}}</time></button>
<p v-if="!loadingTasks&&!taskError&&!pending.length" class="muted caught-up"><CircleCheck :size="16"/>暂无待办</p>
</section>
<p v-if="loadingHeat" role="status" class="muted">正在加载在场统计…</p>
<p v-else-if="heatError" role="alert">在场统计加载失败 · {{heatError}}</p>
<Heatmap v-else-if="occupancy" :report="occupancy"/>
<a v-if="occupancy?.total>occupancy?.items.length" href="#reports/occupancy">查看所有门店</a>
<section v-if="allowed(route('reports/trends'))" class="income"><h2>近 7 天模拟净额</h2>
<p v-if="loadingTrend" role="status" class="muted">正在加载趋势…</p>
<p v-else-if="trendError" role="alert">{{trendError}}</p><div class="chart" :class="{zero:!trend.some(x=>x.netReceiptCent)}" v-else-if="trend.length"><div v-for="x in trend" :key="x.date"><small>{{show('netReceiptCent',x.netReceiptCent)}}</small><i :style="{height:Math.abs(x.netReceiptCent||0)/max*145+2+'px',background:x.netReceiptCent<0?'#d56858':''}"/>{{x.date.slice(5)}}</div></div>
<el-empty v-else description="暂无趋势数据"/></section>

</template>
<DailyReport v-else-if="p==='reports/daily'" :record="record"/>
<template v-else-if="rows">
<Heatmap v-if="p==='reports/occupancy'" :report="record"/>
<RecordTable v-else-if="!inventory" :rows="rows" :columns="columns" @row-click="inspect"
 :empty-text="p==='review-tasks'?'暂无符合条件的异常任务':'暂无记录'">
 <template #default="{row,field}">
  <ReferenceNo v-if="field.endsWith('No')" :value="row[field]"/>
  <span v-else :class="{signal:field==='status'}">{{cellValue(field,row)}}</span>
 </template>
 <template #rowAction><button type="button" class="details-link">详情</button></template>
</RecordTable>
<el-pagination v-if="paged&&Number(record.total)>0" layout="total, prev, pager, next" v-model:current-page="query.page" :page-size="20" :total="Number(record.total)" @current-change="load()"/>
</template>
<Details v-else :record="record" :resource="p">
 <div v-if="isDetails" class="bar detail-actions">
  <el-button v-if="p==='devices/{deviceId}'&&record.provider==='EZVIZ'&&record.providerAccountRef&&allowed(integration)" @click="open(integration,{accountRef:record.providerAccountRef})">接入状态</el-button>
  <el-button v-if="p==='stores/{storeId}'&&allowed(route('devices'))" @click="viewDevices(record.id)">查看设备</el-button>
  <el-button v-if="p==='stores/{storeId}'&&allowed(route('stores/{storeId}/images','post'))&&allowed(route('stores/{storeId}','patch'))" @click="start(route('stores/{storeId}/images','post'))">{{record.images?.length?'更换封面':'上传照片'}}</el-button>
  <Actions compact :links="links.filter(o=>o.p!=='stores/{storeId}/images')" @start="start"/>
  <template v-if="p==='review-tasks/{taskId}'">
   <Handoff :task="record" @changed="load()"/>
   <el-button v-if="record.orderId&&allowed(route('orders/{orderId}'))" @click="open(route('orders/{orderId}'),{orderId:record.orderId})">关联订单</el-button>
   <el-button v-if="record.visitId&&allowed(route('visits/{visitId}'))" @click="open(route('visits/{visitId}'),{visitId:record.visitId})">到店记录</el-button>
  </template>
  <el-button :aria-label="'刷新'+drawerTitle(op)" @click="load()"><RefreshCw :size="15"/></el-button>
 </div>
</Details>
</template>
<el-drawer v-if="p==='staff'" v-model="roleCatalog" append-to-body destroy-on-close title="角色权限" size="min(660px,96vw)">
 <section class="roles"><h2>管理员</h2><p>拥有全部业务权限，可管理员工、配置门店及处理退款。</p>
  <h2>运营人员</h2><p>按员工单独授权，未分配的业务权限默认关闭。</p>
  <Permissions role="OPERATOR" :model-value="permissionOptions"/>
 </section>
</el-drawer>
<el-drawer append-to-body destroy-on-close v-model="drawer" :title="drawerTitle(child)" :size="child?.params.some(f=>f.name==='page')?'min(920px,96vw)':'min(688px,96vw)'" @closed="load()">
<Panel v-if="child" :op="child" :ids="childIds"/>
<template v-else>
<el-button v-if="p.endsWith('/slots')&&allowed(route(p+'/{slotId}','patch'))" @click="start(route(p+'/{slotId}','patch'),focus,{...ids,slotId:focus.slotId||focus.id})">调整时段</el-button>
<el-button v-if="p.endsWith('/credit-events')&&base==='customers'&&allowed(route('credit-events/{creditEventId}/reversal','post'))" @click="start(route('credit-events/{creditEventId}/reversal','post'),focus,{creditEventId:focus.id})">冲正信用记录</el-button>
<DailyReport v-if="p==='reports/trends'" :record="focus"/>
<Details v-else :record="focus" :resource="p"/></template></el-drawer>
<el-dialog v-model="dialog" append-to-body destroy-on-close align-center class="editor"
 :title="action&&caption(action)" :width="accessEdit?'min(600px,94vw)':'min(496px,94vw)'"  :close-on-click-modal="false" :show-close="!saving"
 :close-on-press-escape="!saving" @closed="values={}">
 <form class="edit" @submit.prevent="submit">
  <p class="access-warning" v-if="action.p.endsWith('/departure-confirmation')&&record?.suggestedExitAt">核对回放后确认离场时间。提交后将按确认时间结算并处理退款。</p>
  <p class="access-warning" v-if="p==='staff/{staffId}'&&action.m==='patch'">独立授权会清除原岗位，未结任务将退回队列。{{values.role==='ADMIN'?'管理员将获得全部门店权限。':'保留现有门店范围。'}}</p>
  <p class="access-warning" v-if="p==='staff/{staffId}'&&values.status==='DISABLED'">停用后未结任务将退回队列。</p>
  <p class="access-warning" v-if="action.p.endsWith('/manual-cancellation')">{{record.status==='RESERVED'?'商家主动取消已确认预约，取消完成后商家信用扣 2 分。':'未付款预约取消后释放名额，不扣信用分。'}}</p>
  <p class="access-warning" v-if="action.p==='orders/{orderId}/cancellation'">仅用于已核实的故障。取消后将关闭关联复核任务，不扣商家信用分。</p>
  <div v-show="!reviewing" class="form-fields">
   <template v-for="f in shownFields" :key="f.name">
    <details v-if="f.name==='reason'&&advanced.length" class="rule-more">
     <summary>爽约、离场与灯控</summary>
     <div class="rule-grid"><Field v-for="item in advanced" :key="item.name" :f="item" :resource="p" v-model="values[item.name]"/></div>
    </details>
    <div v-if="f.name==='role'" class="field">
     <span>角色</span>
     <el-radio-group :model-value="values.role" aria-label="角色" @update:model-value="selectRole">
      <el-radio-button value="OPERATOR">运营人员</el-radio-button>
      <el-radio-button value="ADMIN">管理员</el-radio-button>
     </el-radio-group>
    </div>
    <Permissions v-else-if="f.name==='permissions'" editable :role="values.role" v-model="values.permissions"/>
    <Field v-else :f="f" :store-id="context.storeId" :resource="p" :stores="stores" v-model="values[f.name]"/>
   </template>
  </div>
  <template v-if="reviewing">
   <p v-if="editRules&&preview" class="access-warning">将更新 {{preview.affectedUnsoldSlots}} 个未售时段，已售订单沿用原规则。<template v-if="preview.uncoveredMinutes">每天剩余 {{preview.uncoveredMinutes}} 分钟不开放预约。</template></p>
   <dl v-if="summary.length" class="facts"><div v-for="([key,value],i) in summary" :key="i"><dt>{{key}}</dt><dd v-if="Array.isArray(value)" class="grant-diff" :class="{removed:key==='收回权限'}"><span v-for="code in value" :key="code">{{show('permissions',code)}}</span></dd><dd v-else>{{value}}</dd></div></dl>
   <p v-else>确认执行「{{action.title}}」？</p>
   <p v-if="p==='staff/{staffId}'" class="access-warning">{{self?'提交后你将退出登录。':'提交后该员工需重新登录。'}}{{values.status==='DISABLED'?'停用后将无法登录。':''}}{{values.role==='OPERATOR'&&record.role==='ADMIN'?'该账号将失去管理员专属权限。':''}}</p>
   <p v-if="action.m==='delete'" role="alert">删除后无法恢复。</p>
  </template>
  <p v-if="problem" role="alert">{{problem}}</p>
  <footer>
   <el-button ref="backButton" :disabled="saving" @click="reviewing?reviewing=false:dialog=false">{{reviewing?'返回修改':'取消'}}</el-button>
   <el-button v-if="reviewing" :type="action.m==='delete'?'danger':'primary'" native-type="submit" :loading="saving">{{editRules?'保存规则':'确认提交'}}</el-button>
   <el-button v-else type="primary" native-type="submit" :loading="saving">{{editRules?'预览变更':'核对信息'}}</el-button>
  </footer>
 </form>
</el-dialog>
<el-dialog append-to-body :model-value="!!receipt" title="操作结果" width="min(620px,95vw)" @close="receipt=null"><DailyReport v-if="p==='reports/daily'&&receipt.summary" :record="receipt.summary"/>
<Details v-else :record="receipt"/></el-dialog>
</section>
</template>

<style scoped>
.details-link{color:var(--ink-2);padding:3px 0}
.details-link:hover,.details-link:focus-visible{color:var(--signal)}
.rule-more{grid-column:1/-1;border-top:1px solid var(--hair-2);padding-top:12px}
.rule-more summary{cursor:pointer;font-size:14px;font-weight:550;color:var(--ink)}
.rule-grid{display:grid;gap:13px;grid-template-columns:repeat(2,minmax(0,1fr));padding-top:14px}
@media(max-width:520px){.rule-grid{grid-template-columns:1fr}}
</style>
