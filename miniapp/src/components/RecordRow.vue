<script setup>
import MonoIcon from './MonoIcon.vue'
defineProps({
  icon:String,accent:Boolean,day:String,week:String,title:String,subtitle:String,
  note:String,amount:String,unit:String,quiet:Boolean,highlight:Boolean,link:Boolean,first:Boolean
})
defineEmits(['select'])
</script>
<template>
  <view class="record-entry" :class="{ruled:!first}" :role="link?'button':undefined" :hover-class="link?'pressed':'none'" @tap="link&&$emit('select')">
    <view v-if="day" class="record-date">{{day}}<view class="record-caption">{{week}}</view></view>
    <view v-else class="record-icon" :class="{warm:accent}"><MonoIcon :name="icon" :tone="accent?'accent':'item'" :size="19"/></view>
    <view class="record-copy">
      <view class="record-title">{{title}}</view>
      <view v-if="subtitle" class="record-caption">{{subtitle}}</view>
      <view v-if="note" class="record-caption">{{note}}</view>
    </view>
    <view v-if="amount" class="record-value" :class="{quiet,highlight}">{{amount}}<text v-if="unit" class="record-unit"> {{unit}}</text></view>
    <MonoIcon v-if="link" name="ChevronRight" tone="arrow" :size="15"/>
  </view>
</template>
<style scoped>
.record-entry{box-sizing:border-box;display:flex;align-items:center;gap:13px;min-height:71px;padding:10px 0;overflow-wrap:anywhere}
.ruled{border-top:1px solid #232327}
.pressed{opacity:.55}
.record-icon{width:37px;height:37px;background:#222226;border-radius:50%;display:flex;align-items:center;justify-content:center;flex-shrink:0}
.warm{background:#32231e}
.record-date{text-align:center;width:38px;flex-shrink:0;font-size:18px;font-weight:550}
.record-copy{flex:1;min-width:0}
.record-title{font-size:15px;font-weight:600}
.record-caption,.quiet,.record-unit{font-size:12px;color:#aaaab2;font-weight:400}
.record-copy .record-caption{margin-top:4px}
.record-value{font-size:16px;font-weight:550;text-align:right;max-width:41%}
.record-unit{margin-left:4px}
.record-value.quiet{font-size:12px;font-weight:400}
.highlight{color:#ff9066}
@media(max-width:370px){.record-entry{gap:8px}.record-icon,.record-date{width:31px}.record-icon{height:31px}.record-value{font-size:15px}}
</style>
