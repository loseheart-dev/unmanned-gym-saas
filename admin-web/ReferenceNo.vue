<script setup>
defineProps({value:String})
</script>
<template>
<el-tooltip v-if="value?.length>15" :content="value" placement="top" :show-after="120" :hide-after="300">
 <span class="reference" tabindex="0" :aria-label="value">{{value.slice(0,3)}}…{{value.slice(-5)}}</span>
</el-tooltip>
<template v-else>{{value||'—'}}</template>
</template>
<style scoped>
.reference{font-variant-numeric:tabular-nums;cursor:help}
.reference:focus-visible{outline:1px solid var(--signal)}
</style>
