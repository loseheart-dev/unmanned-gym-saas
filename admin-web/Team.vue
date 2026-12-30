<script setup>
import ColumnBands from './ColumnBands.vue'
import RecordTable from './RecordTable.vue'
import {ref,inject,computed,onMounted} from 'vue'
import {ElMessageBox,ElMessage} from 'element-plus'
import {Check,Plus} from '@lucide/vue'
import {desk,call,route} from './api.js'
import {groups} from './permissions.js'
import {show} from './labels.js'
import Permissions from './Permissions.vue'
const {user}=inject('ctx')
const team=ref({staff:[],roles:[],stores:[]}),role=ref(),person=ref(),busy=ref(false),error=ref('')
const parse=x=>typeof x==='string'?JSON.parse(x):x
const templates={'门店店长':['STORE_READ','STORE_CONTROL','ORDER_READ','VISIT_READ','CUSTOMER_READ','REPORT_READ','REVIEW_READ','REVIEW_HANDLE','DEVICE_READ'],'值班人员':['STORE_READ','ORDER_READ','VISIT_READ','REVIEW_READ','REVIEW_HANDLE'],'财务':['ORDER_READ','FINANCE_READ','REPORT_READ'],'设备维护':['STORE_READ','DEVICE_READ','DEVICE_CONTROL','REVIEW_READ','REVIEW_HANDLE']}
const positions=computed(()=>[{name:'商家负责人',permissions:groups.flatMap(x=>x[1])},...team.value.roles])
const roleName=p=>p.role==='ADMIN'?'商家负责人':team.value.roles.find(r=>r.id===p.roleId)?.name||'独立授权'
const storeNames=p=>p.storeIds?team.value.stores.filter(s=>p.storeIds.includes(s.id)).map(s=>s.name).join('、'):'全部门店'
async function load(){
 try{
  const t=await desk('team')
  t.roles.forEach(r=>r.permissions=parse(r.permissions))
  t.staff.forEach(p=>p.storeIds=parse(p.storeIds))
  team.value=t;error.value=''
 }catch(e){error.value=e.message}
}
async function save(operation){
 if(busy.value)return
 busy.value=true
 try{await operation();person.value=role.value=null;await load();ElMessage.success('变更已生效')}
 catch(e){if(e.message)ElMessage.error(e.message)}finally{busy.value=false}
}
function apply(){
 const p=person.value
 save(()=>desk('team/staff/'+p.id,{version:p.version,roleId:p.roleId||null,storeIds:p.all?null:p.storeIds},'PUT'))
}
async function remove(p){
 const {etag}=await call(route('staff/{staffId}'),{staffId:p.id})
 await ElMessageBox.confirm('移除后账号无法恢复，原用户名将保留，未结任务退回队列。','移除 '+p.username+'？',{confirmButtonText:'永久移除',cancelButtonText:'取消',type:'warning'})
 await desk('staff/'+p.id,null,'DELETE',etag)
}
onMounted(load)
</script>
<template>
<section class="workspace">
<p role="alert" v-if="error">{{error}}</p>
<div class="opbar"><h2>成员 · {{team.staff.length}}</h2></div>
<RecordTable :rows="team.staff" :columns="{username:'成员',role:'岗位',stores:'管理范围',status:'状态',...(!user.demo&&{rowAction:'操作'})}"
 :widths="{username:105,role:110,stores:160,rowAction:156}">
 <template #role="{row}">{{roleName(row)}}</template>
 <template #stores="{row}">{{storeNames(row)}}</template>
 <template #status="{row}">{{row.status==='ACTIVE'?'已启用':'已停用'}}</template>
 <template #rowAction="{row}">
 <el-button v-if="row.role!=='ADMIN'" link @click="person={...row,all:!row.storeIds,storeIds:row.storeIds||[]}">岗位与范围</el-button>
<el-button v-if="String(row.id)!==user.id" type="danger" link @click="save(()=>remove(row))">移除</el-button>
 </template>
</RecordTable>
<div class="opbar"><h2>岗位权限矩阵</h2><el-button v-if="!user.demo" type="primary" @click="role={name:'',permissions:[]}"><Plus :size="15"/> 新建岗位</el-button></div>
<ColumnBands class="matrix" :count="positions.length" :heading="145" :cell="114" v-slot="{start,end}">
<table><thead><tr><th>业务权限</th><th v-for="r in positions.slice(start,end)" :key="r.id||0"><button :disabled="!r.id||user.demo" @click="role={...r,permissions:[...r.permissions]}">{{r.name}} <span class="signal" v-if="r.id&&!user.demo">编辑</span></button></th></tr></thead>
<tbody v-for="[group,codes] in groups" :key="group"><tr v-for="(code,i) in codes" :key="code"><td><small>{{i?'':group}}</small>{{show('permissions',code)}}</td><td v-for="r in positions.slice(start,end)" :key="r.id||0"><Check v-if="r.permissions.includes(code)" :size="16" color="var(--ok)" aria-label="已授权"/><span v-else class="muted">—</span></td></tr></tbody></table></ColumnBands>
</section>
<el-dialog :model-value="!!role" @close="role=null" :title="role?.id?'编辑岗位':'新建岗位'" width="min(570px,92vw)">
<template v-if="role">
<div class="bar" v-if="!role.id"><el-button v-for="(codes,name) in templates" :key="name" @click="role={name,permissions:[...codes]}">{{name}}</el-button></div>
<label class="field">岗位名称<el-input maxlength="40" v-model="role.name"/></label>
<Permissions v-model="role.permissions" role="OPERATOR" editable/>
<p v-if="role.id">岗位成员的权限将立即更新，需重新登录。<span v-if="!role.permissions.includes('REVIEW_HANDLE')">未结任务将退回队列。</span></p>
</template><template #footer><el-button @click="role=null">取消</el-button><el-button type="primary" :disabled="!role?.name.trim()" :loading="busy" @click="save(()=>desk('team/roles',role))">保存岗位</el-button></template></el-dialog>
<el-dialog :model-value="!!person" @close="person=null" :title="person?.username" width="min(450px,92vw)">
<template v-if="person"><label class="field">岗位<el-select v-model="person.roleId" placeholder="选择岗位"><el-option v-for="r in team.roles" :key="r.id" :label="r.name" :value="r.id"/><el-option label="撤销业务权限" :value="0"/></el-select></label>
<el-switch v-model="person.all" active-text="全部门店" inactive-text="指定门店"/>
<el-checkbox-group v-if="!person.all" v-model="person.storeIds"><el-checkbox v-for="s in team.stores" :key="s.id" :value="s.id">{{s.name}}</el-checkbox></el-checkbox-group>
<p>{{person.roleId===0?'将清除岗位和全部业务权限。':'将替换原岗位或独立授权。'}}员工需重新登录，未结任务退回队列。</p></template>
<template #footer><el-button @click="person=null">取消</el-button><el-button type="primary" :loading="busy" :disabled="person?.roleId==null||(!person?.all&&!person?.storeIds.length)" @click="apply">确认变更</el-button></template>
</el-dialog>
</template>
