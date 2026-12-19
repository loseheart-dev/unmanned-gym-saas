<script setup>
// 原型的 Lucide 1.7px 描边按 4 倍栅格化，微信无需联网下载或解析 SVG。
defineOptions({options:{virtualHost:true}})
defineProps({name:String,tone:{type:String,default:'fg'},size:{type:Number,default:21}})
</script>
<template>
  <image class="glyph" aria-hidden="true" mode="aspectFit" :style="{width:size+'px',height:size+'px'}"
    :src="'/static/lucide/'+name+'-'+tone+'.png'"/>
</template>
<style scoped>
.glyph{display:inline-block;vertical-align:middle;flex-shrink:0}
</style>
