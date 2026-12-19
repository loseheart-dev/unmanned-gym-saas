<script setup>
import {Headset,Wrench,ReceiptText,TriangleAlert,ChevronRight} from '@lucide/vue'
import {show} from './labels.js'
defineProps({items:Array,shop:Function})
defineEmits(['issue'])
const icons={SOS:Headset,FAULT:Wrench,APPEAL:ReceiptText}
function wait(t){
 if(t.status!=='OPEN')return '处理中'
 const mins=Math.max(0,Math.floor((Date.now()-Date.parse(t.createdAt))/60000))
 return mins<1?'刚刚':mins>=1440?'等待 '+Math.floor(mins/1440)+' 天':'等待 '+(mins>=60?Math.floor(mins/60)+' 小时 ':'')+mins%60+' 分钟'
}
</script>
<template>
<button class="report-task" v-for="t in items" :key="t.id" @click="$emit('issue',t)">
 <span class="marker" :class="{hot:t.category==='SOS'}"><component :is="icons[t.category]||TriangleAlert" :size="18"/></span>
 <span><b>{{items.length===1?show('summary',t.summary):t.note||show('summary',t.summary)}}</b><span class="sub">{{shop(t.storeId)}}　<span :class="{accent:t.category==='SOS'}">{{wait(t)}}</span></span></span><ChevronRight :size="18"/>
</button>
<div v-if="!items.length" class="empty">暂无待处理异常</div>
</template>
