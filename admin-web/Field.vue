<script setup>
import {computed} from 'vue'
import {label,show} from './labels'
const props=defineProps(['f','stores'])
const value=defineModel()
const type=computed(()=>Array.isArray(props.f.type)?props.f.type[0]:props.f.type)
const id=computed(()=>/Id$/.test(props.f.name))
</script>
<template>
<label class="field"><span>{{ label(f.name) }}{{ /Cent$/.test(f.name)?'（分）':'' }}<b v-if="f.r"> *</b></span>
<el-select v-if="f.name==='storeId'&&stores?.length" v-model="value" clearable filterable allow-create placeholder="选择门店或输入编号"><el-option v-for="s in stores" :key="s.id" :label="s.name" :value="String(s.id)"/></el-select>
<el-select v-else-if="f.e||f.options" v-model="value" clearable :multiple="!!f.options"><el-option v-for="x in f.e||f.options" :key="x" :label="show('',x)" :value="x"/></el-select>
<el-select v-else-if="type==='boolean'" v-model="value" clearable><el-option label="是" :value="true"/><el-option label="否" :value="false"/></el-select>
<input v-else-if="f.name==='file'" type="file" accept="image/jpeg,image/png,image/webp" @change="value=$event.target.files[0]">
<el-date-picker v-else-if="f.format==='date'||/^(date|startDate|endDate)$/.test(f.name)" v-model="value" value-format="YYYY-MM-DD"/>
<el-date-picker v-else-if="f.format==='date-time'&&f.name!=='expectedUpdatedAt'" v-model="value" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss[+08:00]" placeholder="北京时间"/>
<el-time-picker v-else-if="/Time$/.test(f.name)" v-model="value" value-format="HH:mm:ss"/>
<el-input-number v-else-if="type==='integer'&&!id" v-model="value" :precision="0" :min="f.min" :max="f.max" controls-position="right"/>
<el-select v-else-if="f.name==='images'" v-model="value" filterable allow-create multiple default-first-option placeholder="输入地址后按回车"/>
<div v-else-if="f.name==='hours'"><div class="bar" v-for="(h,i) in value" :key="i"><el-input-number v-model="h.hour" :min="0" :max="23"/>时<el-input-number v-model="h.capacity" :min="0"/>人<button type="button" @click="value.splice(i,1)">移除</button></div><el-button @click="value.push({hour:value.length,capacity:0})">添加时段</el-button></div>
<el-input v-else v-model="value" :type="/password/i.test(f.name)?'password':['reason','description','resolution'].includes(f.name)?'textarea':'text'" :maxlength="f.maxLength" :placeholder="id?'输入编号':''" clearable/>
<small v-if="f.d&&f.in!=='query'">{{f.d}}</small>
</label>
</template>
