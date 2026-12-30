<script setup>
import {computed,ref} from 'vue'
import {label,show} from './labels'
import {imageSource,useStorePhotos} from './storeDevices.js'
const props=defineProps(['f','stores','resource','storeId'])
const optionLabel=x=>{
 if(props.resource.startsWith('staff')&&x==='ACTIVE')return '启用'
 if(x==='OPEN'&&props.f.name==='status'){
   if(props.resource==='review-tasks')return '待处理'
   if(props.resource.startsWith('stores')&&!props.resource.endsWith('/slots'))return '营业中'
 }
 return show(props.f.name,x)
}
const value=defineModel()
const photoError=ref('')
const pending=computed(()=>props.f.name==='images'&&value.value?.find(photo=>photo instanceof File))
const photos=useStorePhotos(()=>props.f.name==='images'?(value.value||[]).map(item=>
 [typeof item==='string'?imageSource(props.storeId,item):item]):[])
function choosePhoto(event){
 const file=event.target.files[0]
 if(!file)return
 event.target.value=''
 if(!['image/jpeg','image/png','image/webp'].includes(file.type)||file.size>5*1024*1024||!file.size){
  photoError.value='请选择不超过 5 MB 的 JPEG、PNG 或 WebP 图片'
  return
 }
 photoError.value=''
 value.value=[file,...value.value.filter(item=>!(item instanceof File))]
}
function cover(index){
 value.value=[value.value[index],...value.value.filter((_,i)=>index!==i)]
}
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
const unit=computed(()=>{
 const name=props.f.name
 if(name==='slotMinutes')return ''
 if(name.endsWith('Minutes'))return '（分钟）'
 if(name.endsWith('Seconds'))return '（秒）'
 if(name==='noShowLimit')return '（次）'
 return name==='overtimePriceCent'?'（分/分钟）':name.endsWith('Cent')?'（分）':''
})
const id=computed(()=>/Id$/.test(props.f.name))
</script>
<template>
<div class="field full" v-if="f.name==='description'&&resource.startsWith('stores')">
 <label v-for="(section,i) in sections" :key="section" class="field"><span>{{section}}</span>
 <el-input :model-value="content[i]" :type="i===0?'textarea':'text'" :placeholder="['','更衣室、储物柜','跑步机、深蹲架','入口位置与开门步骤'][i]" @update:model-value="updatePart(i,$event)"/>
 </label>
</div>
<div v-else-if="f.name==='images'" class="field full">
 <span>{{label(f.name)}}</span>
 <div class="photo-list">
  <div v-for="(item,i) in value" :key="i" class="photo-edit">
   <el-image v-if="photos[i]" :key="photos[i]" :src="photos[i]" fit="cover" :alt="'照片 '+(i+1)"/>
   <div v-else class="photo-placeholder">{{photos[i]===''?'无法预览':'加载中'}}</div>
   <div>
    <button type="button" v-if="i" @click="cover(i)">设为封面</button>
    <strong v-else>封面</strong>
    <button type="button" :aria-label="'移除照片 '+(i+1)" @click="value=value.filter((_,n)=>i!==n)">移除</button>
   </div>
  </div>
 </div>
 <label v-if="value.length<20||pending" class="photo-input">{{pending?'重新选择':value.length?'上传新封面':'选择封面'}}
  <input type="file" aria-label="选择封面" accept="image/jpeg,image/png,image/webp" @change="choosePhoto">
 </label>
 <span v-else>已满 20 张，请先移除照片</span>
 <span v-if="photoError" role="alert">{{photoError}}</span>
</div>
<label v-else class="field" :class="{full:f.name==='hours'||!!f.options||(resource.startsWith('stores')&&['slotPriceCent','inactivityMinutes'].includes(f.name))}"><span>{{ label(f.name) }}{{unit}}<b v-if="f.r"> *</b></span>
<el-select v-if="f.name==='storeId'&&stores?.length" v-model="value" clearable filterable allow-create placeholder="选择门店"><el-option v-for="s in stores" :key="s.id" :label="s.name" :value="String(s.id)"/></el-select>
<el-select v-else-if="f.e||f.options" v-model="value" :clearable="!f.r" :multiple="!!f.options" :aria-label="label(f.name)"><el-option v-for="x in f.e||f.options" :key="x" :label="optionLabel(x)" :value="x"/></el-select>
<el-select v-else-if="type==='boolean'" v-model="value" clearable><el-option label="是" :value="true"/><el-option label="否" :value="false"/></el-select>
<input v-else-if="f.name==='file'" type="file" accept="image/jpeg,image/png,image/webp" @change="value=$event.target.files[0]">
<el-date-picker v-else-if="f.format==='date'||/^(date|startDate|endDate)$/.test(f.name)" v-model="value" value-format="YYYY-MM-DD"/>
<el-date-picker v-else-if="f.format==='date-time'&&f.name!=='expectedUpdatedAt'" v-model="value" type="datetime" :value-format="f.name==='confirmedExitAt'?'YYYY-MM-DDTHH:mm:ss.SSS[+08:00]':'YYYY-MM-DDTHH:mm:ss[+08:00]'" placeholder="北京时间"/>
<el-time-picker v-else-if="/Time$/.test(f.name)" v-model="value" value-format="HH:mm:ss"/>
<el-input-number v-else-if="type==='integer'&&!id" v-model="value" :aria-label="label(f.name)" :precision="0" :min="f.min" :max="f.max" controls-position="right"/>
<div v-else-if="f.name==='hours'"><div class="bar" v-for="(h,i) in value" :key="i"><el-input-number v-model="h.hour" :min="0" :max="23"/>时<el-input-number v-model="h.capacity" :min="0"/>人<button type="button" @click="value.splice(i,1)">移除</button></div><el-button @click="value.push({hour:value.length,capacity:0})">添加时段</el-button></div>
<el-input v-else v-model="value" :type="/password/i.test(f.name)?'password':['reason','description','resolution'].includes(f.name)?'textarea':'text'" :maxlength="f.maxLength" :placeholder="id?'输入编号':''" clearable/>
<small v-if="f.d&&f.in!=='query'&&/不可撤销|不可恢复|永久|二次确认/.test(f.d)">{{f.d}}</small>
</label>
</template>
<style scoped>
.photo-list{display:grid;gap:12px;grid-template-columns:repeat(auto-fill,minmax(116px,1fr))}
.photo-list:empty{display:none}
.photo-placeholder{display:grid;place-items:center}
.photo-edit .el-image,.photo-placeholder{width:100%;height:84px;border-radius:8px;background:var(--paper-3)}
.photo-edit>div:last-child{display:flex;justify-content:space-between;gap:8px}
.photo-edit button:first-child,.photo-edit strong,.photo-input{color:var(--signal)}
.photo-edit button:hover{text-decoration:underline}
.photo-input{position:relative;justify-self:start;padding:7px 12px;border:1px solid var(--hair-2);border-radius:8px}
.photo-input input{position:absolute;inset:0;width:100%;height:100%;opacity:0;cursor:pointer}
.photo-input:focus-within{outline:2px solid var(--signal)}
</style>
