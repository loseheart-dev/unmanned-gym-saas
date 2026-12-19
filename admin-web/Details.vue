<script setup>
import {computed,inject} from 'vue'
import {imageSource,lowBattery,useStorePhotos} from './storeDevices.js'
import {label} from './labels.js'
import {layout,display} from './detail.js'
import Permissions from './Permissions.vue'
const props=defineProps({record:{type:Object,required:true},resource:{type:String,default:''}})
const {stores}=inject('ctx')
const view=computed(()=>layout(props.resource,props.record))
const gallery=useStorePhotos(()=>props.record.status==='DISABLED'?[]:
 (props.record.images||[]).map(key=>[imageSource(props.record.id,key)]))
const previews=computed(()=>gallery.value.filter(Boolean))
const text=k=>display(k,props.record,props.resource,stores.value)
const tone=v=>['ONLINE','SUCCEEDED','SETTLED','ACTIVE','RESOLVED','ON_SALE','FINISHED'].includes(v)?'good':
 ['OFFLINE','DISABLED','FAILED','PAYMENT_DUE','FROZEN'].includes(v)?'warn':''
const names={evidenceSummary:'异常情况',summary:'事件摘要',reason:'操作原因',batteryPercent:'剩余电量',observedAt:'最后上报',validDays:'有效期',storeId:'所属门店'}
</script>
<template>
<article class="record">
 <header v-if="view.title||view.badges.length||$slots.default" class="record-head">
  <div class="identity" v-if="view.title||view.badges.length">
   <h2 v-if="view.title">{{text(view.title)}}</h2>
   <span v-for="k in view.badges" :key="k" class="badge" :class="tone(record[k])">{{text(k)}}</span>
  </div>
  <slot/>
 </header>
 <dl class="highlights" v-if="view.metrics.length">
  <div v-for="k in view.metrics" :key="k" :class="{low:k==='batteryPercent'&&lowBattery(record)}">
   <dt>{{names[k]||label(k)}}</dt>
   <dd :class="{number:/Cent$|Count$|Rate$|batteryPercent|capacity|creditScore/.test(k)}">{{text(k)}}</dd>
   <div v-if="k==='batteryPercent'" class="charge"><i :style="{width:record[k]+'%'}"/></div>
  </div>
 </dl>
 <section v-for="k in view.notes" :key="k" class="record-note">
  <h3>{{names[k]||label(k)}}</h3><p>{{text(k)}}</p>
 </section>
 <Permissions v-if="record.role" :role="record.role" :model-value="record.permissions||[]"/>
 <section v-for="s in view.sections" :key="s.name">
  <h3>{{s.name}}</h3>
  <dl class="field-grid">
   <div v-for="k in s.fields" :key="k" :class="{wide:['address','description','images','cancelReason'].includes(k)}">
    <dt>{{names[k]||label(k)}}</dt>
    <dd v-if="k==='images'&&gallery.length&&record.status!=='DISABLED'" class="gallery">
     <div v-for="(src,i) in gallery" :key="i">
      <el-image v-if="src" :key="src" :src="src" fit="cover" :alt="'门店照片 '+(i+1)" :preview-src-list="previews" :initial-index="previews.indexOf(src)" preview-teleported/>
      <div v-else class="photo-placeholder">{{src===''?'无法预览':'加载中'}}</div>
      <span v-if="i===0">封面</span>
     </div>
    </dd>
    <dd v-else :class="{intro:k==='description'}">{{text(k)}}</dd>
   </div>
  </dl>
 </section>
 <details v-for="k in view.objects" :key="k">
  <summary>{{label(k)}} <span v-if="Array.isArray(record[k])"> · {{record[k].length}}</span></summary>
  <Details v-for="(item,i) in [record[k]].flat()" :key="i" :record="item"/>
 </details>
 <details v-if="view.ids.length">
  <summary>编号与版本</summary>
  <dl class="field-grid"><div v-for="k of view.ids" :key="k"><dt>{{label(k)}}</dt><dd>{{text(k)}}</dd></div></dl>
 </details>
</article>
</template>
<style scoped>
.gallery{display:flex;gap:8px;flex-wrap:wrap}
.gallery>div{position:relative}
.gallery span{position:absolute;bottom:6px;right:6px;padding:2px 6px;border-radius:4px;font-size:11px;color:white;background:#101012bc;pointer-events:none}
.gallery .photo-placeholder{display:grid;place-items:center;width:108px;height:72px;border-radius:8px;background:var(--paper-3);color:var(--ink-2)}
.gallery .el-image{display:block;width:108px;height:72px;border-radius:8px;cursor:zoom-in}
.field-grid dd.intro{white-space:pre-line;line-height:1.8}
.record{max-width:810px;display:grid;gap:24px;grid-template-columns:minmax(0,1fr);overflow-wrap:anywhere;color:var(--ink);font-size:14px}
.record-head,.identity{display:flex;align-items:center;flex-wrap:wrap;gap:9px}
.record-head{gap:16px;justify-content:space-between}
.identity h2{font-size:21px;line-height:1.35;letter-spacing:-.4px;margin:0 3px 0 0}
.badge{display:inline-flex;align-items:center;border-radius:6px;padding:3px 9px;font-size:12px;font-weight:500;background:#ffffff12;color:#dddde1}
.good{background:#5fe39a15;color:var(--ok)}
.warn,.low dd{color:#ff996c}
.warn{background:#ff78301c}
.highlights,.record-note p{background:var(--paper-2);border:1px solid var(--hair);border-radius:12px;padding:18px}
.highlights{display:flex;flex-wrap:wrap;gap:18px}
.highlights>div{flex:auto;min-width:125px}
.highlights>div+div{border-left:1px solid var(--hair);padding-left:20px}
dt{font-size:13px;font-weight:400;color:var(--ink-2)}
dd{margin:4px 0 0;font-weight:500}
.highlights dd{font-weight:600;font-size:17px;line-height:1.55}
.highlights dd.number{font-size:23px;line-height:1.25}
.charge{width:min(112px,100%);height:4px;margin-top:9px;background:var(--hair-2);border-radius:3px;overflow:hidden}
.charge i{display:block;height:100%;background:var(--ok)}
.low i{background:#ff996c}
h3{font-size:14px;margin:0 0 12px}
.record-note p{padding:14px 16px;line-height:1.75;white-space:pre-wrap}
.field-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px 26px}
.wide{grid-column:1/-1}
details{border-top:1px solid var(--hair);padding-top:16px}
summary{font-size:13px;color:var(--ink-2);cursor:pointer}
summary:hover{color:var(--ink)}
details>.record,details>dl{margin-top:14px;padding:16px;border:1px solid var(--hair);border-radius:10px}
@media(max-width:560px){.highlights{display:grid;gap:14px}.highlights>div+div{border:0;padding:0}.field-grid{grid-template-columns:repeat(auto-fit,minmax(145px,1fr));gap:14px}.identity h2{font-size:19px}}
:global(.light .record-head .badge:not(.good):not(.warn)){color:var(--ink-2);background:var(--paper-3)}
:global(.light .record .warn),:global(.light .record .low dd){color:var(--signal)}
</style>
