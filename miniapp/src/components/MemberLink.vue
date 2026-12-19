<script setup>
import MonoIcon from './MonoIcon.vue'
defineProps({icon:String,title:String,value:String})
defineEmits(['select'])
</script>
<template>
  <view class="link" role="button" @tap="$emit('select')">
    <MonoIcon :name="icon" tone="item"/>
    <text class="name">{{title}}</text><text v-if="value" class="value">{{value}}</text>
    <MonoIcon name="ChevronRight" tone="arrow" :size="17"/>
  </view>
</template>
<style scoped>
.link{display:flex;align-items:center;gap:12px;min-height:53px;font-size:16px;color:#f3f3f4}
.link:active{opacity:.55}
.name{flex:1;min-width:0;overflow-wrap:anywhere}
.value{color:#aaaab2;font-size:12px;max-width:48%;text-align:right;overflow-wrap:anywhere}
</style>
