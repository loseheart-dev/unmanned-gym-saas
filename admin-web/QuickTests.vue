<script setup>
import {ref,watch,onBeforeUnmount} from 'vue'
import {studioCall} from './api.js'

const props=defineProps({store:String,gate:String,active:Boolean,occupants:Number,passCount:Number})
const scenarios=[
 {value:'ENTRY',label:'立即扫码入场'},
 {value:'ENDING',label:'即将结束 · 剩 5 分钟'},
 {value:'OVERTIME',label:'已超时 2 分钟'}
]
const clock=new Intl.DateTimeFormat('zh-CN',{
 timeZone:'Asia/Shanghai',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'
})
const time=value=>clock.format(new Date(value))
const data=ref(null),loading=ref(false),loadError=ref(false),expanded=ref(false)
const userId=ref(''),scenario=ref('ENTRY'),pending=ref(''),target=ref(null)
const notice=ref(''),error=ref(''),now=ref(Date.now())
let version=0,readVersion=0,disposed=false,reading=false,lastRead=0

async function load(store,current,background=false){
 const read=++readVersion
 const latest=()=>current===version&&read===readVersion
 reading=true
 loading.value=!background
 lastRead=Date.now()
 try{
  const result=await studioCall(store,'quick-tests')
  if(latest()){
   data.value=result
   loadError.value=false
   if(target.value&&!result.tests.some(row=>row.orderId===target.value.orderId))target.value=null
  }
 }catch(e){
  if(!latest())return
  if([401,403,404].includes(e.status)){
   data.value=null
   expanded.value=false
   target.value=null
   loadError.value=false
  }
  else loadError.value=true
 }finally{
  if(latest()){loading.value=false;reading=false}
 }
}
watch([()=>props.store,()=>props.active],([store,active])=>{
 const current=++version
 reading=false
 data.value=null
 loadError.value=false
 loading.value=false
 expanded.value=false
 userId.value=''
 scenario.value='ENTRY'
 notice.value=''
 error.value=''
 target.value=null
 if(active&&store)load(store,current)
},{immediate:true})
// Reuse changes already observed by the studio. A renewal may leave occupancy unchanged.
function refresh(){
 if(expanded.value&&props.active&&props.store&&data.value&&!pending.value&&!reading&&!document.hidden)
  load(props.store,version,true)
}
watch([()=>props.occupants,()=>props.passCount],(values,old)=>{
 if(data.value?.tests.length&&values.some((value,index)=>value!=null&&old[index]!=null&&value!==old[index]))
  refresh()
})
watch(expanded,(open,_,cleanup)=>{
 if(!open)return
 now.value=Date.now()
 refresh()
 const timer=setInterval(()=>{
  const previous=now.value
  now.value=Date.now()
  if(data.value?.tests.length&&(now.value-lastRead>=30000||data.value.tests.some(test=>{
   const end=Date.parse(deadline(test))
   return previous<end&&now.value>=end
  })))refresh()
 },1000)
 document.addEventListener('visibilitychange',refresh)
 cleanup(()=>{
  clearInterval(timer)
  document.removeEventListener('visibilitychange',refresh)
 })
})
onBeforeUnmount(()=>{
 disposed=true
 version++
})

const deadline=test=>test.authorizedEndAt||test.endAt
function status(test){
 if(test.visitStatus==='LEFT')return '已离场'
 const remaining=Date.parse(deadline(test))-now.value
 if(test.visitStatus!=='IN_STORE'&&test.scenario==='ENTRY')return remaining<=0?'预约时段已结束':'待入场'
 if(remaining<=0&&test.exitGraceMinutes>0&&remaining+test.exitGraceMinutes*60000>=0)return '离场宽限中'
 if(remaining<=0)return '已超时'
 if(remaining<=5*60*1000)return '即将结束'
 return Date.parse(deadline(test))>Date.parse(test.endAt)?'在场 · 已续时':'已入场'
}
function retry(){
 if(!reading&&!pending.value)load(props.store,version)
}

async function changeTest(test){
 const {store,gate,active}=props
 if(!active||!data.value||pending.value||loading.value||(!test&&(!userId.value||!gate)))return
 const current=version
 // A background snapshot taken before this write must never restore a cleared row.
 readVersion++
 reading=false
 pending.value=test?.orderId||'create'
 target.value=null
 notice.value=''
 error.value=''
 try{
  if(test){
   const cleared=await studioCall(store,'quick-tests/'+encodeURIComponent(test.orderId)+'/clear',{})
   if(cleared!==true)throw Error('未收到清理成功的回执')
   if(current!==version)return
   data.value.tests=data.value.tests.filter(row=>row.orderId!==test.orderId)
   notice.value='已清理测试订单 '+test.orderId
  }else{
   const created=await studioCall(store,'quick-tests',{userId:userId.value,gateId:gate,scenario:scenario.value})
   if(current!==version)return
   now.value=Date.now()
   data.value.tests=[created,...data.value.tests.filter(row=>row.orderId!==created.orderId)]
   userId.value=''
   notice.value='测试已创建'
  }
 }catch(e){
  if(current!==version)return
  error.value=e.status?e.message:'未收到操作结果，请核对测试记录后再试'
  if(!e.status||e.status===404)await load(store,current)
 }finally{
  // 门店切走又切回时，本次写入可能晚于该门店新一轮读取。
  if(!disposed&&current!==version&&props.active&&props.store===store)await load(store,version)
  pending.value=''
 }
}
</script>

<template>
 <details v-if="data" class="quick-tests" :open="expanded" @toggle="expanded=$event.currentTarget.open">
  <summary>快速测试</summary>
  <div v-if="expanded" class="quick-tests-body">
   <form class="quick-tests-form" @submit.prevent="changeTest()">
    <label>
     <span>会员</span>
     <el-select v-model="userId" filterable clearable aria-label="会员"
      :placeholder="data.members.length?'搜索姓名或会员编号':'本店暂无可选会员'" :disabled="!!pending||!data.members.length">
      <el-option v-for="member in data.members" :key="member.userId"
       :label="member.name ? member.name+' · '+member.userId : member.userId" :value="member.userId"/>
     </el-select>
    </label>
    <label>
     <span>场景</span>
     <el-select v-model="scenario" aria-label="场景" :disabled="!!pending">
      <el-option v-for="option in scenarios" :key="option.value" :label="option.label" :value="option.value"/>
     </el-select>
    </label>
    <el-button native-type="submit" type="primary" :loading="pending==='create'"
     :disabled="!!pending||loading||!gate||!userId">创建测试</el-button>
   </form>
   <p v-if="notice" role="status" class="quick-tests-notice">{{notice}}</p>
   <p v-if="error" role="alert">{{error}}</p>
   <div v-if="loadError" class="bar">
    <span role="status">测试记录暂时无法刷新</span>
    <el-button link @click="retry">重试</el-button>
   </div>
   <ul v-if="data.tests.length" class="quick-tests-list" aria-label="测试记录">
    <li v-for="test in data.tests" :key="test.orderId">
     <div>
      <div class="quick-tests-row-title">
       <strong>{{test.name||test.userId}}</strong>
       <span class="quick-tests-status" :class="{'quick-tests-overdue':status(test)==='已超时'}">{{status(test)}}</span>
      </div>
      <small>订单 {{test.orderId}}</small>
      <div class="quick-tests-times">
       <time :datetime="test.startAt">{{time(test.startAt)}}</time>
       <span>–</span>
       <time :datetime="deadline(test)">{{time(deadline(test))}}</time>
      </div>
     </div>
     <el-button size="small" :aria-label="'清理测试订单 '+test.orderId" :loading="pending===test.orderId"
      :disabled="!!pending||loading" @click="target=test">清理</el-button>
    </li>
   </ul>
   <p v-else class="muted">暂无测试记录</p>
  </div>
 </details>
 <div v-else-if="loadError" class="quick-tests bar">
  <span role="status">快速测试暂时不可用</span>
  <el-button link @click="retry">重试</el-button>
 </div>
 <el-dialog v-if="target" :model-value="true" title="清理快速测试" width="min(420px, calc(100% - 32px))"
  append-to-body @close="target=null">
  <p>将清理 {{target.name||target.userId}} 的测试订单 {{target.orderId}}。此操作无法撤销。</p>
  <template #footer>
   <el-button @click="target=null">取消</el-button>
   <el-button type="danger" @click="changeTest(target)">确认清理</el-button>
  </template>
 </el-dialog>
</template>

<style scoped src="./quickTests.css"></style>
