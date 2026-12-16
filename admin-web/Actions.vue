<script setup>
import {computed} from 'vue'
import {Plus} from '@lucide/vue'
import {caption} from './detail.js'
const props=defineProps({links:Array,compact:Boolean})
defineEmits(['start'])
const primary=computed(()=>props.links.slice(0,props.compact?2:3))
const more=computed(()=>props.links.slice(primary.value.length))
</script>
<template>
 <el-button v-for="o in primary" :key="o.m+o.p" :type="compact||o.m==='get'?'default':'primary'" @click="$emit('start',o)">
  <Plus v-if="/^(新增|创建|添加)/.test(o.title)" :size="15"/>{{caption(o)}}
 </el-button>
 <el-dropdown v-if="more.length" trigger="click" @command="o=>$emit('start',o)">
  <el-button>更多操作</el-button>
  <template #dropdown><el-dropdown-menu>
   <el-dropdown-item v-for="o in more" :key="o.m+o.p" :command="o">{{caption(o)}}</el-dropdown-item>
  </el-dropdown-menu></template>
 </el-dropdown>
</template>
