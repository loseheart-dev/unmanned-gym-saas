<script setup>
import {Info,ArrowUpRight} from '@lucide/vue'
import {rate} from './dashboard.js'
defineProps({label:String,value:[String,Number],unit:String,note:String,tip:String,icon:[Object,Function],action:Boolean,arrow:Boolean,accent:Boolean,negative:Boolean,current:Number,previous:Number})
</script>
<template>
<component :is="action?'button':'div'" class="stat" :data-act="action?'open':null">
 <span class="stat-title"><component v-if="icon" :is="icon" :size="18"/>{{label}}<ArrowUpRight v-if="arrow" :size="18"/>
 <span v-if="tip" class="info" tabindex="0" :data-tip="tip" role="img" :aria-label="tip"><Info :size="18"/></span></span>
 <strong class="value" :class="{accent:accent&&!negative,neg:negative,long:String(value).length>11}">{{value}}<small v-if="unit">{{unit}}</small></strong>
 <span v-if="note" class="sub">{{note}}<template v-if="previous!=null">　<span :class="{accent:previous>0&&current>=previous}">{{previous>0?(current>previous?'↑ ':current<previous?'↓ ':'')+rate(Math.abs(current-previous),previous):'—'}}</span></template></span>
</component>
</template>
