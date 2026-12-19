<script setup>
import {computed} from 'vue'
import {dateKey} from '../time.mjs'
import MonoIcon from './MonoIcon.vue'
const props=defineProps({month:String,places:Array,selected:String,all:String,disabled:Boolean})
defineEmits(['month','place'])
const choices=computed(()=>[{id:'',name:props.all},...props.places])
const index=computed(()=>Math.max(0,choices.value.findIndex(x=>x.id===props.selected)))
</script>
<template>
  <view class="record-filter">
    <picker mode="date" fields="month" :value="month" :end="dateKey().slice(0,7)" :disabled="disabled" @change="$emit('month',$event.detail.value)">
      <view class="filter-button">{{month.slice(0,4)}} 年 {{Number(month.slice(5))}} 月 <view class="down"><MonoIcon name="ChevronRight" :size="15"/></view></view>
    </picker>
    <picker class="filter-place" :range="choices" range-key="name" :value="index" :disabled="disabled" @change="$emit('place',choices[$event.detail.value].id)">
      <view class="filter-button"><text class="filter-name">{{choices[index].name}}</text><view class="down"><MonoIcon name="ChevronRight" tone="arrow" :size="15"/></view></view>
    </picker>
  </view>
</template>
<style scoped>
.record-filter,.filter-button{display:flex;align-items:center;justify-content:space-between;gap:4px}
.record-filter{font-size:14px;font-weight:500;margin:5.34px 0 11.34px}
.filter-button{height:44px;white-space:nowrap}
.filter-button:active{opacity:.55}
.filter-place{max-width:52%;min-width:0;color:#aaaab2}
.filter-name{overflow:hidden;text-overflow:ellipsis}
.down{display:flex;transform:rotate(90deg)}
</style>
