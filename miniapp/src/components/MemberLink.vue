<script setup>
defineProps({icon:String,title:String,value:String})
defineEmits(['select'])
</script>
<template>
  <view class="link" role="button" @tap="$emit('select')">
    <uni-icons :type="icon" color="#ccccd2" :size="20"/>
    <text class="name">{{title}}</text><text v-if="value" class="value">{{value}}</text>
    <uni-icons type="forward" color="#a5a5ac" :size="15"/>
  </view>
</template>
<style scoped>
.link{display:flex;align-items:center;gap:16rpx;min-height:100rpx;font-size:29rpx;color:#f2f1ee;border-bottom:1px solid #252529}
.link:active{opacity:.65}
.name{flex:1}
.value{color:#b6b6bf;font-size:26rpx}
</style>
