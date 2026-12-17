<script setup>
import {ref,inject} from 'vue'
import {ElMessage} from 'element-plus'
import {desk} from './api.js'
const {user}=inject('ctx'),props=defineProps({task:Object}),emit=defineEmits(['changed'])
const modal=ref(false),staff=ref([]),target=ref(),reason=ref(''),busy=ref(false)
async function open(){
 try{
  staff.value=await desk('support/handlers'+(props.task.storeId?'?storeId='+props.task.storeId:''))
  target.value=undefined;reason.value='';modal.value=true
 }catch(e){ElMessage.error(e.message)}
}
async function submit(){
 busy.value=true
 try{
  await desk('review-tasks/'+props.task.id+'/handoff',{expectedUpdatedAt:props.task.updatedAt,target:target.value?'STAFF':'MANUAL_QUEUE',staffId:target.value||null,reason:reason.value})
  modal.value=false;emit('changed');ElMessage.success('已更新负责人')
 }catch(e){ElMessage.error(e.message)}finally{busy.value=false}
}
</script>
<template>
<el-button v-if="task.status!=='RESOLVED'&&!user.demo&&(user.role==='ADMIN'||(user.permissions?.includes('REVIEW_HANDLE')&&String(task.assigneeId)===user.id))" @click="open">{{task.assigneeId?'转交':'分派'}}</el-button>
<el-dialog append-to-body v-model="modal" title="调整负责人" width="min(440px,92vw)">
<label class="field">交给<el-select v-model="target" placeholder="选择负责人"><el-option v-if="task.assigneeId" :value="0" label="退回待领取队列"/><el-option v-for="a in staff" :key="a.id" :value="a.id" :label="a.username" :disabled="String(a.id)===String(task.assigneeId)"/></el-select></label>
<label class="field">交接事项<el-input type="textarea" v-model="reason" maxlength="500"/></label>
<template #footer><el-button @click="modal=false">取消</el-button><el-button type="primary" :disabled="target==null||!reason.trim()" :loading="busy" @click="submit">确认</el-button></template>
</el-dialog>
</template>
