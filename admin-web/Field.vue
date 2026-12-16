<script setup>
import {computed} from 'vue'
import {label,show} from './labels'
const props=defineProps(['f','stores','resource'])
const optionLabel=x=>{
 if(props.resource.startsWith('staff')&&x==='ACTIVE')return '启用'
 if(x==='OPEN'&&props.f.name==='status'){
   if(props.resource==='review-tasks')return '待处理'
   if(props.resource.startsWith('stores')&&!props.resource.endsWith('/slots'))return '营业中'
 }
 return show(props.f.name,x)
}
const value=defineModel()
const sections=['门店介绍','设施','器械','入场指引']
const content=computed(()=>{
 const parts=['','','','']
 for(const line of (value.value||'').split(/\r?\n/)){
  const match=line.match(/^\s*(设施|器械|入场指引)[：:]\s*(.*)$/)
  const i=match?sections.indexOf(match[1]):0
  parts[i]+=(parts[i]?i?'、':'\n':'')+(match?match[2]:line)
 }
 return parts
})
function updatePart(index,text){
 const parts=[...content.value]
 parts[index]=text
 value.value=parts.map((v,i)=>v&&i?sections[i]+'：'+v:v).filter(Boolean).join('\n')
}
const type=computed(()=>Array.isArray(props.f.type)?props.f.type[0]:props.f.type)
const id=computed(()=>/Id$/.test(props.f.name))
</script>
<template>
<div class="field full" v-if="f.name==='description'&&resource.startsWith('stores')">
 <label v-for="(section,i) in sections" :key="section" class="field"><span>{{section}}</span>
 <el-input :model-value="content[i]" :type="i===0?'textarea':'text'" :placeholder="['','更衣室、储物柜','跑步机、深蹲架','入口位置与开门步骤'][i]" @update:model-value="updatePart(i,$event)"/>
 </label>
</div>
<label v-else class="field" :class="{full:f.name==='images'||f.name==='hours'||!!f.options}"><span>{{ label(f.name) }}{{ /Cent$/.test(f.name)?'（分）':'' }}<b v-if="f.r"> *</b></span>
<el-select v-if="f.name==='storeId'&&stores?.length" v-model="value" clearable filterable allow-create placeholder="选择门店"><el-option v-for="s in stores" :key="s.id" :label="s.name" :value="String(s.id)"/></el-select>
<el-select v-else-if="f.e||f.options" v-model="value" clearable :multiple="!!f.options"><el-option v-for="x in f.e||f.options" :key="x" :label="optionLabel(x)" :value="x"/></el-select>
<el-select v-else-if="type==='boolean'" v-model="value" clearable><el-option label="是" :value="true"/><el-option label="否" :value="false"/></el-select>
<input v-else-if="f.name==='file'" type="file" accept="image/jpeg,image/png,image/webp" @change="value=$event.target.files[0]">
<el-date-picker v-else-if="f.format==='date'||/^(date|startDate|endDate)$/.test(f.name)" v-model="value" value-format="YYYY-MM-DD"/>
<el-date-picker v-else-if="f.format==='date-time'&&f.name!=='expectedUpdatedAt'" v-model="value" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss[+08:00]" placeholder="北京时间"/>
<el-time-picker v-else-if="/Time$/.test(f.name)" v-model="value" value-format="HH:mm:ss"/>
<el-input-number v-else-if="type==='integer'&&!id" v-model="value" :precision="0" :min="f.min" :max="f.max" controls-position="right"/>
<div v-else-if="f.name==='images'" class="photo-list">
 <span v-if="!value?.length">暂无照片</span>
 <el-tag v-for="(key,i) in value" :key="key" closable @close="value=value.filter((_,n)=>i!==n)">{{i===0?'封面':'照片 '+(i+1)}}</el-tag>
</div>
<div v-else-if="f.name==='hours'"><div class="bar" v-for="(h,i) in value" :key="i"><el-input-number v-model="h.hour" :min="0" :max="23"/>时<el-input-number v-model="h.capacity" :min="0"/>人<button type="button" @click="value.splice(i,1)">移除</button></div><el-button @click="value.push({hour:value.length,capacity:0})">添加时段</el-button></div>
<el-input v-else v-model="value" :type="/password/i.test(f.name)?'password':['reason','description','resolution'].includes(f.name)?'textarea':'text'" :maxlength="f.maxLength" :placeholder="id?'输入编号':''" clearable/>
<small v-if="f.d&&f.in!=='query'&&/不可撤销|不可恢复|永久|二次确认/.test(f.d)">{{f.d}}</small>
</label>
</template>
<style scoped>
.photo-list{display:flex;gap:8px;flex-wrap:wrap}
</style>
