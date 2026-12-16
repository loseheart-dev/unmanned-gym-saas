<script setup>
import {computed} from 'vue'
import {ShieldCheck} from '@lucide/vue'
import {groups,codes,missingViews} from './permissions.js'
import {show} from './labels.js'
const props=defineProps({role:String,editable:Boolean})
const value=defineModel({default:()=>[]})
const admin=computed(()=>props.role==='ADMIN')
const selected=computed(()=>admin.value?codes:value.value)
const missing=computed(()=>missingViews(selected.value))
const visible=items=>items.filter(x=>selected.value.includes(x))
</script>
<template>
<section class="grants" aria-label="业务权限">
 <h3>业务权限 <span>{{admin?'全部权限':selected.length+' / '+codes.length}}</span></h3>
 <p v-if="admin" class="privileged"><ShieldCheck :size="17"/>管理员可管理员工、分配权限及执行全部业务操作。</p>
 <template v-if="!admin||!editable">
  <template v-for="[name,items] of groups" :key="name">
   <section v-if="editable||visible(items).length" class="grant-row">
    <h4>{{name}}</h4>
    <el-checkbox-group v-if="editable" v-model="value" :aria-label="name">
     <el-checkbox v-for="code in items" :key="code" :value="code">{{show('permissions',code)}}</el-checkbox>
    </el-checkbox-group>
    <div v-else class="grant-tags"><span v-for="code in visible(items)" :key="code">{{show('permissions',code)}}</span></div>
   </section>
  </template>
  <p v-if="!editable&&!selected.length" class="muted">尚未分配业务权限</p>
  <p v-if="missing.length" class="access-note">进入对应页面还需授予「{{show('permissions',missing)}}」。</p>
 </template>
</section>
</template>
<style scoped>
.grants h3,.privileged,.grant-tags{display:flex;align-items:center;gap:8px}
.grants h3{justify-content:space-between;font-size:14px;margin-bottom:10px}
.grants h3 span,h4{color:var(--ink-2);font-size:13px;font-weight:500;margin:0}
.grant-row{display:grid;grid-template-columns:100px 1fr;align-items:baseline;padding:11px 0;gap:6px;border-bottom:1px solid var(--hair)}
.grant-row:last-child{border:0;padding-bottom:0}
.grant-tags{flex-wrap:wrap;gap:6px}
.grant-tags span,.privileged{font-size:13px;background:var(--paper-3);padding:4px 9px;border-radius:6px;color:var(--ink)}
.privileged{padding:12px;line-height:1.55}
.privileged svg{flex:none;color:var(--ok)}
.el-checkbox-group{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:0 10px}
.grants .el-checkbox{display:inline-flex;gap:0;min-width:0;margin:0;height:29px}
.access-note{margin-top:12px;color:#ffb27c;font-size:13px}
@media(max-width:580px){.grant-row{grid-template-columns:1fr}.el-checkbox-group{grid-template-columns:repeat(auto-fit,minmax(130px,1fr))}}
</style>
