<script setup>
import {ref,computed} from 'vue'
import {useElementWidth} from './useElementWidth.js'

// Keep row headings alongside each group of columns when a matrix wraps.
const props=defineProps({count:Number,heading:Number,cell:Number})
const frame=ref(null)
const width=useElementWidth(frame)
const bands=computed(()=>{
 const capacity=Math.max(1,Math.floor((width.value-props.heading)/props.cell))
 const count=width.value?Math.ceil(props.count/capacity):1
 const size=Math.ceil(props.count/count)
 return Array.from({length:count},(_,i)=>({start:i*size,end:Math.min(props.count,(i+1)*size)}))
})
</script>
<template>
<div ref="frame" class="bands">
 <slot v-for="band in bands" :key="band.start" v-bind="band"/>
</div>
</template>
<style scoped>
.bands{display:grid;grid-template-columns:minmax(0,1fr);gap:18px;min-width:0}
</style>
