<script setup>
import {ref,computed,onMounted,onBeforeUnmount} from 'vue'
import {TriangleAlert,ChevronRight} from '@lucide/vue'
import {day,weekday,money,peak} from './dashboard.js'
const props=defineProps({rows:Array,past:Array,canOpen:Boolean})
defineEmits(['open'])
const compare=defineModel('compare',{default:true})
const plot=ref(),width=ref(0),height=ref(0)
let resize
onMounted(()=>{
 resize=new ResizeObserver(()=>{width.value=plot.value.clientWidth;height.value=plot.value.clientHeight})
 resize.observe(plot.value)
})
onBeforeUnmount(()=>resize?.disconnect())
const refundPeak=computed(()=>props.rows[peak(props.rows.map(r=>r.refundCent))])
const graph=computed(()=>{
 const w=width.value,h=height.value,current=props.rows,previous=compare.value&&props.past||[]
 const values=current.concat(previous).map(r=>r.netReceiptCent/100)
 const hi=Math.max(...values,0),lo=Math.min(...values,0)
 const target=Math.max(hi/4,-lo/4,0.01)
 const exponent=10**Math.floor(Math.log10(target))
 const unit=[1,1.5,2,2.5,3,4,5,6,7,8,10].find(u=>u*exponent>=target)*exponent
 const max=unit*4,min=Math.min(-unit,Math.floor(lo/unit-.34)*unit)
 const left=Math.max(45,Math.max(...[max,min].map(n=>n.toLocaleString('zh-CN').length))*7+10)
 const right=w-21,top=14,bottom=h-32,step=Math.max(1,(right-left)/(current.length-1))
 const x=i=>left+i*step,y=v=>top+(max-v)/(max-min)*(bottom-top)
 const path=rows=>rows.map((r,i)=>(i?'L':'M')+x(i)+' '+y(r.netReceiptCent/100)).join(' ')
 const ticks=Array.from({length:Math.round((max-min)/unit)+1},(_,i)=>({v:(4-i)*unit,y:y((4-i)*unit)}))
 const points=current.map((r,i)=>{
  const cx=x(i),cy=y(r.netReceiptCent/100),hot=r===refundPeak.value,last=i===current.length-1
  const from=cx-(i?step/2:Math.min(18,step/2)),to=cx+(last?Math.min(18,step/2):step/2)
  const negative=r.netReceiptCent<0
  return {date:r.date,cx,cy,hot,negative,net:money(r.netReceiptCent),
   label:last||i%Math.ceil(48/step)===0&&right-cx>=43,
   dot:current.length<=14||negative||hot||last,
   tip:day(r.date)+'　'+weekday(r.date)+'|净额 '+money(r.netReceiptCent)+'|收款 '+money(r.receiptCent)+'|退款 '+money(r.refundCent)+
     (previous.length?'|上期 '+day(previous[i].date)+'　'+money(previous[i].netReceiptCent):''),
   style:{left:(from+to)/2+'px',width:to-from+'px','--y':cy+'px','--cx':cx-from+'px'}}
 })
 let lastLabel=-Infinity
 for(const pt of points.filter(p=>p.negative)){
  pt.labelX=Math.max(left,Math.min(pt.cx,w-pt.net.length*3.6))
  pt.showNet=pt.labelX-lastLabel>pt.net.length*7+6
  if(pt.showNet)lastLabel=pt.labelX
 }
 return {ticks,left,right,points,current:path(current),previous:path(previous),fill:path(current)+' L'+right+' '+y(0)+' L'+left+' '+y(0)+' Z'}
})
</script>
<template>
<section class="panel">
 <div class="between">
  <h2>{{past?'每日净额':'近 '+rows.length+' 天净额'}}</h2>
  <div v-if="past" class="legend">
   <button v-if="refundPeak" class="peak-alert" :disabled="!canOpen" @click="$emit('open',refundPeak.date)"><TriangleAlert :size="18"/>{{day(refundPeak.date)}} 退款高峰　{{money(refundPeak.refundCent)}}</button>
   <span class="row tight"><i/>本期</span><button class="row tight" :aria-pressed="compare" @click="compare=!compare"><i class="dash"/>上期</button>
  </div>
  <a v-else class="link" href="#reports/trends">营收趋势<ChevronRight :size="18"/></a>
 </div>
 <div class="plot" :class="{large:past}" ref="plot">
  <svg aria-hidden="true" v-if="width">
   <defs><linearGradient id="revenueFill" x1="0" x2="0" y1="0" y2="1"><stop stop-color="#ff7945" stop-opacity=".22"/><stop offset="1" stop-color="#ff7945" stop-opacity="0"/></linearGradient></defs>
   <g v-for="t in graph.ticks" :key="t.v">
    <text :x="graph.left-10" :y="t.y+4" text-anchor="end">{{t.v.toLocaleString('zh-CN')}}</text>
    <line :x1="graph.left" :x2="graph.right" :y1="t.y" :y2="t.y" :stroke="t.v?'var(--grid)':'#67676f'" :stroke-dasharray="t.v?'3 4':null"/>
   </g>
   <path :d="graph.fill" fill="url(#revenueFill)"/>
   <path v-if="graph.previous" :d="graph.previous" fill="none" stroke="#88888e" stroke-width="1.6" stroke-dasharray="5 5" stroke-linejoin="round"/>
   <path :d="graph.current" fill="none" stroke="var(--a)" stroke-width="2.4" stroke-linejoin="round"/>
   <g v-for="p in graph.points" :key="p.date">
    <text v-if="p.label" :x="p.cx" :y="height-4" text-anchor="middle">{{day(p.date)}}</text>
    <circle v-if="p.dot" :cx="p.cx" :cy="p.cy" :r="p.hot?4.7:3.5" :stroke="p.negative?'var(--red)':'var(--a)'" fill="var(--paper)" stroke-width="2.2"/>
    <text v-if="past&&p.showNet" class="neg" :x="p.labelX" :y="Math.min(p.cy+17,height-19)" text-anchor="middle">{{p.net}}</text>
   </g>
  </svg>
  <button v-for="p in graph.points" :key="p.date" class="point" :style="p.style" :data-tip="p.tip" :aria-label="day(p.date)+' 净额 '+p.net+(canOpen?' 查看当日流水':'')" :aria-disabled="!canOpen" @click="canOpen&&$emit('open',p.date)"/>
 </div>
</section>
</template>
