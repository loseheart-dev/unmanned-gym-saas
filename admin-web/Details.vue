<script setup>
import {label,show} from './labels'
defineProps(['record'])
</script>
<template><dl class="facts"><div v-for="(v,k) in record" :key="k" v-show="k!=='etag'"><dt>{{label(k)}}</dt><dd><details v-if="v&&typeof v==='object'"><summary>{{Array.isArray(v)?v.length+' 项':'展开'}}</summary><Details :record="v"/></details><template v-else>{{show(k,v)}}</template></dd></div></dl></template>
