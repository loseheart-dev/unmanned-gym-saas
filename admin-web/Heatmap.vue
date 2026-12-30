<script setup>
import ColumnBands from './ColumnBands.vue'
import {computed,ref,watch} from 'vue'
import {localTime,reading} from './occupancy.js'
const props=defineProps({report:Object})
const chosen=ref(null)
watch(()=>props.report,()=>chosen.value=null)
const rows=computed(()=>props.report?.items||[])
const hours=computed(()=>rows.value[0]?.buckets.map(b=>localTime(b.startAt).slice(0,2))||[])
const peak=computed(()=>Math.max(1,...rows.value.flatMap(r=>r.buckets.map(b=>b.peakOccupancy??0))))
const coverageOnly=computed(()=>rows.value.every(r=>r.buckets.every(b=>b.peakOccupancy==null)))
const tiles=computed(()=>rows.value.map(row=>({
 ...row,buckets:row.buckets.map(b=>{
  const {text,level,description}=reading(b,coverageOnly.value)
  const title=row.storeName+' · '+localTime(b.startAt)+' – '+localTime(b.endAt)+'　'+description+
   '　采样 '+b.observedSamples+' / '+b.expectedSamples
  return {...b,text,title,level:level==null?null:level/peak.value}
 })
})))
</script>
<template>
<section class="occupancy">
<h2>{{coverageOnly?'分时采样覆盖率':'分时在场人数'}} <small>{{report.date}}{{coverageOnly?'':'　每小时在场峰值 · 人'}}</small></h2>
<ColumnBands v-if="rows.length" class="matrix" :count="hours.length" :heading="108" :cell="38" v-slot="{start,end}">
<div class="strip" :style="{'--cols':end-start}">
<span>门店</span><span v-for="h in hours.slice(start,end)" :key="h">{{h}}</span>
<template v-for="r in tiles" :key="r.storeId">
<strong>{{r.storeName}}</strong>
<button v-for="b in r.buckets.slice(start,end)" :key="b.startAt" :title="b.title" :aria-label="b.title"
 :aria-pressed="chosen?.bucket===b" @click="chosen={bucket:b,text:b.title}"
 :class="{bright:b.level>=.48,unknown:b.level==null,partial:b.observedSamples<b.expectedSamples&&b.level!=null}"
 :style="{'--level':b.level||0}">{{b.text}}</button>
</template>
</div></ColumnBands>
<p v-else>暂无门店数据</p>
<p v-if="chosen" aria-live="polite">{{chosen.text}}</p>
</section>
</template>
<style scoped>
small,.strip span,p{color:var(--ink-2);font-size:13px;font-weight:400}
p{min-height:20px;margin:12px 0 0}
.matrix{padding:10px;overflow-wrap:anywhere}
.strip{display:grid;grid-template-columns:min(108px,40%) repeat(var(--cols),minmax(0,1fr));gap:4px;text-align:center;align-items:center}
strong,.strip span:first-child{text-align:left;font-weight:500}
button{font-size:12px;height:34px;border-radius:4px;background:rgba(242,241,238,calc(.05 + var(--level)*.78));color:var(--ink);font-weight:600}
button.bright{color:#080809}
button.unknown{background:repeating-linear-gradient(125deg,#202023 0 2px,#17171a 2px 6px);color:var(--ink-2)}
button.partial{text-decoration:underline;text-underline-offset:5px}
button:hover,button[aria-pressed=true]{outline:2px solid var(--signal);outline-offset:-2px}
</style>
