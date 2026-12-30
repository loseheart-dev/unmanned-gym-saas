<script setup>
import {computed,ref} from 'vue'
import {tableLayout} from './tableLayout.js'
import {useElementWidth} from './useElementWidth.js'

const props=defineProps({
 rows:{type:Array,required:true},
 columns:{type:Object,required:true},
 widths:{type:Object,default:()=>({})},
 emptyText:{type:String,default:'暂无记录'},
 plain:Boolean,
 onRowClick:Function
})
const frame=ref(null)
const width=useElementWidth(frame)
const groups=computed(()=>tableLayout(props.columns,props.widths,width.value))
const grouped=computed(()=>groups.value.some(col=>col.keys.length>1))
const current=ref(null)
function select(row){
 if(!props.onRowClick)return
 current.value=row
 props.onRowClick(row)
}
</script>

<template>
<div ref="frame" class="records" :class="{framed:!plain,interactive:onRowClick}">
 <table :class="{grouped}" :style="grouped?{'--tracks':groups.map(g=>g.width).join(' '),'--lines':Math.max(...groups.map(g=>g.keys.length))}:null">
  <thead><tr>
   <th v-for="col in groups" :key="col.keys[0]" scope="col" :class="{num:col.numeric}" :style="{width:grouped?null:col.width}">
    <div v-for="key in col.keys" :key="key" class="line">
     <slot :name="'heading-'+key">{{columns[key]}}</slot>
    </div>
   </th>
  </tr></thead>
  <tbody>
   <tr v-for="(row,i) in rows" :key="row.id??i" :class="{selected:current===row}" @click="select(row)">
    <td v-for="col in groups" :key="col.keys[0]" :class="{num:col.numeric}">
     <div v-for="key in col.keys" :key="key" class="line">
      <slot :name="key" :row="row"><slot :row="row" :field="key">{{row[key]??'—'}}</slot></slot>
     </div>
    </td>
   </tr>
  </tbody>
 </table>
 <div v-if="!rows.length&&emptyText" class="no-rows">{{emptyText}}</div>
</div>
</template>

<style scoped>
.records{container-type:inline-size;min-width:0;font-size:13px;font-variant-numeric:tabular-nums}
.records table{width:100%;table-layout:fixed;white-space:normal;overflow-wrap:anywhere}
.records :is(th,td){line-height:1.55;text-wrap:pretty}
.framed{border:1px solid var(--hair);border-radius:var(--radius);background:#151517;overflow:clip}
.framed :is(th,td){padding:7px clamp(5px,.86cqi,14px);height:44px;border:0}
.framed :is(th,td):first-child{padding-left:clamp(10px,1.7cqi,16px)}
.framed :is(th,td):last-child:not(.num){text-align:center}
.framed :is(th,td).num+:not(.num):not(:last-child){text-align:center}
.framed th{height:40px;background:#1d1d21;color:#bebec7;font-weight:500}
.framed tbody tr{border-top:1px solid var(--hair)}
.framed tbody tr:is(:hover,.selected,:focus-within){background:#202024}
.light .framed{background:var(--paper-2)}
.light .framed th{background:var(--paper-3);color:var(--ink-2)}
.light .framed tbody tr:is(:hover,.selected,:focus-within){background:#fff4ed}
.interactive tbody tr{cursor:pointer}
.no-rows{text-align:center;padding:22px 0;color:var(--ink-2)}
.grouped :is(thead,tbody){display:block}
.records table.grouped{display:block}
.records .grouped tr{display:grid;grid-template-columns:var(--tracks);grid-template-rows:repeat(var(--lines),auto)}
.records .grouped :is(th,td){min-width:0;height:auto;display:grid;grid-row:1/-1;grid-template-rows:subgrid;align-items:center}
.grouped .line{min-width:0}
.grouped .line:only-child{grid-row:1/-1}
.line+.line{color:var(--ink-2);font-size:12px;font-weight:400;margin-top:2px}
@container(max-width:520px){
 .records :is(th,td){font-size:12px;padding-inline:5px}
}
</style>
