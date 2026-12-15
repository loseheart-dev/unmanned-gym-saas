<script setup>
import {computed,ref,inject,onMounted} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import routes from './routes.json'
import {call,route,uid} from './api'
import {label,show} from './labels'
import Field from './Field.vue'
import Details from './Details.vue'
const {allowed,stores,refreshStores}=inject('ctx')
const props=defineProps({op:Object,ids:{type:Object,default:()=>({})}})
const op=props.op,p=op.p
const chinaDate=(days=0)=>new Date(Date.now()+28800000-days*86400000).toISOString().slice(0,10)
const query=ref({date:chinaDate(),startDate:chinaDate(6),endDate:chinaDate(),page:1,pageSize:20,...props.ids})
const filters=op.params.filter(f=>f.in==='query'&&!['page','pageSize'].includes(f.name)||f.in==='path'&&!props.ids[f.name])
const paged=op.params.some(f=>f.name==='page')
const result=ref(),error=ref(''),loading=ref(false),trend=ref([]),pending=ref([]),trendError=ref('')
const record=computed(()=>result.value?.data)
const rows=computed(()=>record.value?.items||record.value?.buckets||(Array.isArray(record.value)?record.value:null))
const columns=computed(()=>{
 const keys=[...new Set(rows.value?.flatMap(x=>Object.keys(x))||[])].filter(k=>!['etag','merchantId'].includes(k))
 const first=['orderNo','visitNo','paymentNo','name','nickname','username','storeName','status','type','category','provider','channel','amountCent','priceCent','phoneMasked','capacity','reservedCount','createdAt']
 return [...new Set([...first.filter(k=>keys.includes(k)),...keys])].slice(0,8)
})
const max=computed(()=>Math.max(1,...trend.value.map(x=>Math.abs(x.netReceiptCent||0))))
const child=ref(),focus=ref(),childIds=ref({}),drawer=ref(false)
const action=ref(),dialog=ref(false),values=ref({}),saving=ref(false),problem=ref(''),receipt=ref(),preview=ref()
let key,tag,context,previous
const base=p.split('/')[0]
const detail=routes.find(o=>o.m==='get'&&o.p.startsWith(p+'/{')&&o.p.endsWith('}')&&allowed(o))
const links=routes.filter(o=>allowed(o)&&!(o.p===p&&o.m===op.m)&&(
 (o.p===p&&o.m!=='get')||o.p.startsWith(p+'/video/')||
 (o.p.startsWith(p+'/')&&!o.p.slice(p.length+1).includes('/')&&!o.p.endsWith('}')&&
 !['merchant/credit','merchant/credit-events'].includes(o.p))))
const related={'customers/{userId}/orders':'orders/{orderId}','customers/{userId}/visits':'visits/{visitId}',settlements:'visits/{visitId}/settlement','settlement-revisions':'visits/{visitId}/settlement'}
function missing(fields,obj){
 return fields.find(f=>f.r&& !f.type?.includes('null') && (obj[f.name]==null||obj[f.name]===''))
}
let sequence=0
async function load(reset=false){
 const run=++sequence
 if(reset)query.value.page=1
 const miss=missing(filters,query.value)
 if(miss){error.value='请选择或填写'+label(miss.name);result.value=null;loading.value=false;return}
 loading.value=true;error.value='';trendError.value=''
 try{
 const res=await call(op,query.value)
 if(run!==sequence)return
 result.value=res
 if(p==='dashboard'){
 const {storeId,startDate,endDate}=query.value
 const [a,b]=await Promise.allSettled([call(route('reports/trends'),{storeId,startDate,endDate}),
 allowed(route('review-tasks'))?call(route('review-tasks'),{page:1,pageSize:5}):null])
 if(run!==sequence)return
 trend.value=a.value?.data.items||[];pending.value=b.value?.data.items||[]
 trendError.value=a.reason?.message||b.reason?.message||''
 }
 }catch(e){if(run===sequence){error.value=e.message;result.value=null}}
 finally{if(run===sequence)loading.value=false}
}
onMounted(()=>{if(!missing(filters,query.value))load()})
function open(o,ids=props.ids,row){
 child.value=o;childIds.value=ids;focus.value=row;drawer.value=true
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
 context=ids;tag=row?.etag||result.value?.etag
 action.value=o;problem.value='';key=uid();previous=null
 const init={}
 for(const f of o.fields){
 const n=f.name
 if(f.type==='array')init[n]=[]
 if(['name','model','address','description','longitude','latitude','images','capacity','cardType','priceCent','totalCount','permissions','role','openTime','closeTime','endsNextDay','is24h','slotPriceCent','overtimePriceCent','overtimeCapCent','defaultEntryDeviceId'].includes(n)&&row?.[n]!=null)init[n]=JSON.parse(JSON.stringify(row[n]))
 if(n==='expectedUpdatedAt')init[n]=row?.updatedAt
 if(n==='expectedVersion')init[n]=row?.version
 if(n==='expectedSettlementVersion')init[n]=row?.settlementVersion
 if(n==='date')init[n]=query.value.date
 if(n==='storeId')init[n]=query.value.storeId
 if(n==='previewHash')init[n]=preview.value?.previewHash
 if(o.p.endsWith('/rules')&&preview.value?.[n]!=null)init[n]=preview.value[n]
 }
 values.value=init;dialog.value=true
}
async function submit(){
 if(saving.value)return
 const o=action.value,v=values.value
 const miss=missing(o.fields,v)
 if(miss){problem.value='请填写'+label(miss.name);return}
 saving.value=true;problem.value=''
 try{
 const description=Object.entries({...context,...v}).filter(([k])=>!/password/i.test(k)).map(([k,x])=>label(k)+' '+show(k,x)).join(' · ')
 await ElMessageBox.confirm(description||'继续执行此操作？',o.title,{confirmButtonText:'确认提交',cancelButtonText:'返回修改',type:'warning'})
 const fingerprint=JSON.stringify(v,(_,x)=>x instanceof File?[x.name,x.size,x.lastModified]:x)
 if(previous&&previous!==fingerprint)key=uid()
 previous=fingerprint
 const res=await call(o,{...context,...v},key,tag)
 dialog.value=false
 if(o.p.endsWith('/rule-preview'))preview.value={...v,previewHash:res.data.previewHash}
 else if(o.p.endsWith('/rules'))preview.value=null
 if(o.p==='me/password'){location.reload();return}
 ElMessage.success(res.accepted?'已受理，请查询最终状态':'提交成功')
 if(res.data&&Object.keys(res.data).length)receipt.value=res.data
 if(base==='stores')refreshStores()
 if(o.m==='delete'){result.value=null;return}
 await load()
 }catch(e){if(e instanceof Error)problem.value=e.message}
 finally{saving.value=false}
}
</script>
<template>
<section class="screen" v-loading="loading">
<form class="bar filters" @submit.prevent="load(true)">
<Field v-for="f in filters" :key="f.name" :f="f" :stores="stores" v-model="query[f.name]"/>
<el-button native-type="submit" :disabled="loading">{{filters.length?'查询':'刷新'}}</el-button>
<el-button v-for="o in links" :key="o.m+o.p" :type="o.m==='get'?'default':'primary'" @click="start(o)">{{o.title}}</el-button>
</form>
<el-alert v-if="error" :title="error" type="error" :closable="false"/>
<template v-if="record">
<template v-if="p==='dashboard'">
<div class="kpis"><div v-for="k in ['todayNetReceiptCent','confirmedInStoreCount','storeCount','openReviewCount']" class="kpi" :key="k"><span>{{label(k)}}</span><strong class="kpi-value">{{show(k,record[k])}}</strong></div></div>
<p class="muted">人数未知门店 {{record.unknownOccupancyStoreCount??'—'}}　·　更新于 {{show('asOf',record.asOf)}}</p>
<div class="grid"><section><h2>近 7 天净收入</h2>
<div class="chart" v-if="trend.length"><div v-for="x in trend" :key="x.date"><small>{{show('netReceiptCent',x.netReceiptCent)}}</small><i :style="{height:Math.abs(x.netReceiptCent||0)/max*145+2+'px',background:x.netReceiptCent<0?'#d56858':''}"/>{{x.date.slice(5)}}</div></div>
<el-empty v-else description="暂无趋势数据"/></section>
<section v-if="allowed(route('review-tasks'))"><h2>最近复核任务 <a href="#review-tasks">全部 ↗</a></h2>
<button class="lineitem" v-for="r in pending" :key="r.id" @click="open(route('review-tasks/{taskId}'),{taskId:r.id})">{{r.category}} · {{r.id}} <span>{{show('status',r.status)}} →</span></button>
<el-empty v-if="!pending.length" description="暂无任务"/></section></div><p role="alert">{{trendError}}</p>
</template>
<template v-else-if="rows">
<el-table :data="rows" @row-click="inspect" empty-text="暂无记录" highlight-current-row>
<el-table-column v-for="k in columns" :key="k" :label="label(k)" :min-width="/At$/.test(k)?190:145" show-overflow-tooltip><template #default="{row}"><span :class="{signal:k==='status'||row[k]==='MOCK'}">{{show(k,row[k])}}</span></template></el-table-column>
<el-table-column fixed="right" width="86"><template #default><button>详情 ↗</button></template></el-table-column>
</el-table>
<el-pagination v-if="paged" layout="total, prev, pager, next" v-model:current-page="query.page" :page-size="20" :total="Number(record.total)" @current-change="load()"/>
</template>
<Details v-else :record="record"/>
</template>
<el-drawer append-to-body destroy-on-close v-model="drawer" :title="child?.title||'记录详情'" size="min(880px, 96vw)" @closed="load()">
<Panel v-if="child" :op="child" :ids="childIds"/>
<template v-else>
<el-button v-if="p.endsWith('/slots')&&allowed(route(p+'/{slotId}','patch'))" @click="start(route(p+'/{slotId}','patch'),focus,{...ids,slotId:focus.slotId||focus.id})">调整时段</el-button>
<el-button v-if="p.endsWith('/credit-events')&&base==='customers'&&allowed(route('credit-events/{creditEventId}/reversal','post'))" @click="start(route('credit-events/{creditEventId}/reversal','post'),focus,{creditEventId:focus.id})">冲正信用记录</el-button>
<Details :record="focus"/></template></el-drawer>
<el-dialog v-model="dialog" append-to-body destroy-on-close :title="action?.title" width="min(540px,95vw)" :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" @closed="values={}">
<form class="edit" @submit.prevent="submit"><Field v-for="f in action.fields" :key="f.name" :f="f" :stores="stores" v-model="values[f.name]"/>
<p v-if="problem" role="alert">{{problem}}</p>
<el-button type="primary" native-type="submit" :loading="saving">核对并提交</el-button></form>
</el-dialog>
<el-dialog append-to-body :model-value="!!receipt" title="操作结果" width="min(620px,95vw)" @close="receipt=null"><Details :record="receipt"/></el-dialog>
</section>
</template>
