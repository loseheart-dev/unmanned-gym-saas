<script setup>
import {ref,computed,inject,onMounted,onUnmounted} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {RefreshCw,Paperclip} from '@lucide/vue'
import {desk,uid,route} from './api.js'
import {show} from './labels.js'
import Panel from './Panel.vue'
import Handoff from './Handoff.vue'
const props=defineProps({path:String})
const {user,allowed,subscribeTickets,alerts}=inject('ctx')
const sent=props.path==='messages',page=ref(1),rows=ref([]),shops=ref([]),focus=ref(),draft=ref(''),filter=ref(''),busy=ref(false),error=ref(''),form=ref(),contact=ref(false),related=ref(false)
const can=code=>!user.value.demo&&(user.value.role==='ADMIN'||user.value.permissions?.includes(code))
const mine=computed(()=>!focus.value?.assigneeId||String(focus.value.assigneeId)===String(user.value.id))
const shown=computed(()=>rows.value.filter(r=>!filter.value||r.category===filter.value))
const titles={FAULT:'故障反馈',SOS:'现场求助',APPEAL:'费用申诉'},status={OPEN:'待受理',PROCESSING:'处理中',RESOLVED:'已办结'}
const stamp=x=>x?show('time',x.endsWith('Z')?x.replace(' ','T'):x+'Z'):'—'
const shop=id=>shops.value.find(s=>s.id===id)?.name
let unsubscribe,sequence=0,sendKey
async function load(){
 const n=++sequence
 try{
  const list=await desk(props.path+'?page='+page.value)
  if(n===sequence){rows.value=list;error.value=''}
 }catch(e){if(n===sequence){rows.value=[];error.value=e.message}}
}
async function open(row){
 try{
  const record=await desk('support/'+row.id)
  if(focus.value?.id!==row.id)draft.value=''
  focus.value=record
 }catch(e){ElMessage.error(e.message)}
}
async function refresh(){
 await Promise.all([load(),alerts(),focus.value&&open(focus.value)])
}
async function save(fn){
 if(busy.value)return
 busy.value=true
 try{await fn();await refresh()}catch(e){if(e?.message)ElMessage.error(e.message)}finally{busy.value=false}
}
function reply(resolve){
 save(async()=>{
  const item=focus.value
  await desk('support/'+item.id+'/reply',{expectedUpdatedAt:item.updatedAt,content:draft.value.trim(),resolve})
  draft.value='';ElMessage.success(resolve?'已办结并通知会员':'回复已发送')
 })
}
const creditable=computed(()=>focus.value?.payments?.filter(p=>p.status==='SUCCEEDED'&&String(p.orderId)===String(focus.value.orderId)).reduce((n,p)=>n+(p.kind==='RECEIPT'?p.amountCent:-p.amountCent),0)||0)
function resolveOrder(cancel){
 const t=focus.value
 save(async()=>{
  const reason=draft.value.trim()
  if(!reason||reason.length>255)return ElMessage.warning('请填写 1 至 255 字的处理原因')
  const path='orders/'+t.orderId+(cancel?'/cancellation':'/refunds')
  const content=cancel?'将取消本段预约，撤回通行权益后原路退款或返还卡次。故障取消不扣商家信用分。':'将原路退还预约费 ¥'+(creditable.value/100).toFixed(2)+'，同时办结该请求。'
  await ElMessageBox.confirm(content,cancel?'故障取消预约':'退还预约费',{type:'warning',confirmButtonText:'确认处理',cancelButtonText:'返回'})
  const response=await desk(path,{reviewTaskId:String(t.id),reason,...(cancel?{}:{amountCent:creditable.value})})
  draft.value=''
  ElMessage.success(response.status==='CANCEL_PENDING'?'已受理，等待撤权完成':'处理完成')
 })
}
function claim(){
 save(()=>desk('review-tasks/'+focus.value.id+'/processing',{expectedUpdatedAt:focus.value.updatedAt,reason:'受理会员请求'}))
}
function compose(){
 sendKey=uid();form.value={storeId:shops.value[0]?.id,title:'',content:'',userId:''}
}
function publish(){
 save(async()=>{
  const f=form.value
  await ElMessageBox.confirm('将发送给'+shop(f.storeId)+(f.userId?'的会员 '+f.userId:'所有有预约记录的会员')+'，发送后不可撤回。','发布通知',{confirmButtonText:'发布',cancelButtonText:'返回编辑'})
  const result=await desk('messages',{...f,userId:f.userId||null},'POST',null,sendKey)
  form.value=null;page.value=1;ElMessage.success('已发送给 '+result.id+' 位会员')
 })
}
async function configure(){
 try{shops.value=await desk('support/stores');contact.value=true}catch(e){ElMessage.error(e.message)}
}
onMounted(async()=>{
 if(!sent&&!user.value.demo)unsubscribe=subscribeTickets(load)
 load()
 if(sent)try{shops.value=await desk('support/stores')}catch(e){error.value=e.message}
})
onUnmounted(()=>{unsubscribe?.();sequence++})
</script>
<template>
<section class="workspace">
<div class="opbar">
<h2 v-if="sent">发送记录</h2>
<el-radio-group v-else v-model="filter"><el-radio-button value="">全部</el-radio-button><el-radio-button v-for="(name,key) in titles" :key="key" :value="key">{{name}}</el-radio-button></el-radio-group>
<div class="bar"><el-button @click="refresh" aria-label="刷新"><RefreshCw :size="15"/></el-button>
<el-button v-if="!sent&&can('STORE_CONTROL')" @click="configure">门店电话</el-button>
<el-button type="primary" v-if="sent&&can('REVIEW_HANDLE')" @click="compose">发布通知</el-button></div>
</div>
<p role="alert" v-if="error">{{error}}</p>
<el-table v-if="sent" :data="rows" empty-text="暂无发送记录">
<el-table-column label="通知" min-width="240"><template #default="{row}"><b>{{row.title}}</b><div class="muted">{{row.content}}</div></template></el-table-column>
<el-table-column label="门店" prop="storeName"/><el-table-column label="会员编号" prop="userId"/><el-table-column label="发送人" prop="author"/>
<el-table-column label="时间" min-width="170"><template #default="{row}">{{stamp(row.createdAt)}}</template></el-table-column>
<el-table-column label="状态" width="82"><template #default="{row}">{{row.seen?'已读':'未读'}}</template></el-table-column></el-table>
<el-table v-else :data="shown" @row-click="open" empty-text="暂无服务请求">
<el-table-column label="服务请求" min-width="280"><template #default="{row}"><b :class="{urgentText:row.category==='SOS'&&row.status!=='RESOLVED'}">{{titles[row.category]}}</b> <Paperclip v-if="row.hasPhoto" :size="13"/><div class="muted ellipsis">{{row.description}}</div></template></el-table-column>
<el-table-column label="门店" prop="storeName"/><el-table-column label="收到时间" min-width="175"><template #default="{row}">{{stamp(row.createdAt)}}</template></el-table-column>
<el-table-column label="负责人"><template #default="{row}">{{row.assignee||'待领取'}}</template></el-table-column>
<el-table-column label="进度"><template #default="{row}"><span :class="{signal:row.status==='OPEN'}">{{status[row.status]}}</span></template></el-table-column>
<el-table-column width="82"><template #default="{row}"><el-button link @click.stop="open(row)">查看</el-button></template></el-table-column></el-table>
<div v-if="page>1||rows.length===50" class="opbar"><el-button :disabled="page===1" @click="page--;load()">上一页</el-button>{{page}}<el-button :disabled="rows.length<50" @click="page++;load()">下一页</el-button></div>
</section>
<el-drawer :model-value="!!focus" @close="focus=null" size="min(540px,96vw)" :title="focus?.storeName" destroy-on-close>
<article v-if="focus" class="case">
<div class="opbar"><h2>{{titles[focus.category]}}</h2><span class="signal">{{status[focus.status]}}</span></div>
<p class="muted">会员 {{focus.userId}} · {{stamp(focus.createdAt)}}</p>
<blockquote>{{focus.description}}</blockquote>
<el-image v-if="focus.photo" fit="cover" style="width:130px;height:100px;border-radius:10px" :src="'data:image/jpeg;base64,'+focus.photo" :preview-src-list="['data:image/jpeg;base64,'+focus.photo]" preview-teleported/>
<div class="opbar" v-if="focus.orderNo"><span>预约 {{focus.orderNo}} · {{show('status',focus.orderStatus)}}</span><el-button v-if="allowed(route('orders/{orderId}'))" @click="related=true">核查订单</el-button></div>
<div class="opbar" v-for="p in focus.payments" :key="p.paymentNo"><span>{{show('channel',p.channel)}} · {{p.kind==='RECEIPT'?'收款':'退款'}} · {{p.paymentNo}}</span><b>¥{{(p.amountCent/100).toFixed(2)}}</b></div>
<div class="opbar"><h2>{{focus.assignee||'待领取'}}</h2><div class="bar">
<el-button v-if="can('REVIEW_HANDLE')&&focus.status==='OPEN'" @click="claim" :loading="busy">受理</el-button>
<Handoff :task="focus" @changed="refresh"/></div></div>
<el-timeline><el-timeline-item v-for="(h,i) in focus.history" :key="i" :timestamp="stamp(h.createdAt)" placement="top"><b>{{h.action}}　{{h.actor}}</b><p>{{h.content}}</p></el-timeline-item></el-timeline>
<p v-if="focus.resolution&&focus.history.at(-1)?.action!=='已办结'">{{focus.resolution}}</p>
<template v-if="can('REVIEW_HANDLE')&&mine&&focus.status!=='RESOLVED'">
<el-input type="textarea" v-model="draft" placeholder="回复会员或填写处理原因" :rows="3" maxlength="500" show-word-limit/>
<div class="bar" v-if="user.role==='ADMIN'&&focus.orderId&&focus.category!=='SOS'">
<el-button v-if="focus.orderStatus==='RESERVED'&&focus.category==='FAULT'" type="danger" link :disabled="busy" @click="resolveOrder(true)">故障取消预约</el-button>
<el-button v-if="creditable>0&&['IN_USE','FINISHED','NO_SHOW'].includes(focus.orderStatus)" link type="danger" :disabled="busy" @click="resolveOrder(false)">退还预约费 ¥{{(creditable/100).toFixed(2)}}</el-button>
</div>
<div class="opbar"><el-button :disabled="!draft.trim()" :loading="busy" @click="reply(false)">发送进展</el-button><el-button type="primary" :disabled="!draft.trim()" :loading="busy" @click="reply(true)">回复并办结</el-button></div></template>
<el-drawer append-to-body v-model="related" title="关联订单" size="min(620px,96vw)" destroy-on-close @closed="refresh"><Panel v-if="related" :op="route('orders/{orderId}')" :ids="{orderId:focus.orderId}"/></el-drawer>
</article></el-drawer>
<el-dialog v-model="contact" title="门店服务电话" width="min(470px,94vw)">
<div v-for="s in shops" :key="s.id" class="opbar"><span>{{s.name}}</span><el-input style="width:190px" v-model="s.phone" placeholder="含区号或手机号" maxlength="24"/><el-button :loading="busy" @click="save(async()=>{await desk('support/stores/'+s.id,{phone:s.phone||''},'PUT');ElMessage.success('电话已更新')})">保存</el-button></div></el-dialog>
<el-dialog :model-value="!!form" @close="form=null" title="发布通知" width="min(480px,94vw)"><template v-if="form">
<label class="field">门店<el-select v-model="form.storeId"><el-option v-for="s in shops" :key="s.id" :value="s.id" :label="s.name"/></el-select></label>
<label class="field">会员编号<el-input v-model="form.userId" placeholder="留空发给本店有预约记录的会员"/></label>
<label class="field">标题<el-input v-model="form.title" maxlength="60"/></label><label class="field">正文<el-input v-model="form.content" type="textarea" maxlength="500" :rows="5"/></label></template>
<template #footer><el-button @click="form=null">取消</el-button><el-button type="primary" :disabled="!form?.title.trim()||!form?.content.trim()||!form?.storeId" :loading="busy" @click="publish">确认发布</el-button></template>
</el-dialog>
</template>
