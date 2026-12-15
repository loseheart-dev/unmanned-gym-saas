<script setup>
import {ref,computed,provide,onMounted} from 'vue'
import {ElMessage} from 'element-plus'
import {route,authenticate,call,preview} from './api'
import {paths} from './icons'
import {menu} from './menu'
import Panel from './Panel.vue'
const user=ref(),login=ref({}),busy=ref(false),error=ref(''),stores=ref([])
const path=ref(location.hash.slice(1))
window.onhashchange=()=>path.value=location.hash.slice(1)
function allowed(o){
 if(!o||!user.value||o.pending)return false
 if(user.value.demo&&o.m!=='get')return false
 if(user.value.role==='ADMIN')return true
 const codes=o.access.match(/[A-Z]+_[A-Z_]+/g)
 return codes?codes.some(c=>user.value.permissions?.includes(c)):!o.access.includes('ADMIN')
}
const nav=computed(()=>menu.map(([key,name,pages])=>({key,name,tabs:Object.entries(pages).filter(([p])=>allowed(route(p)))})).filter(g=>g.tabs.length))
const group=computed(()=>nav.value.find(g=>g.tabs.some(([p])=>p===path.value))||nav.value[0])
const page=computed(()=>group.value?.tabs.find(([p])=>p===path.value)||group.value?.tabs[0])
async function refreshStores(){
 if(allowed(route('stores')))try{stores.value=(await call(route('stores'),{page:1,pageSize:100})).data.items}catch{stores.value=[]}
}
provide('ctx',{allowed,stores,refreshStores})
function demoLogin(){
 preview(true)
 error.value=''
 login.value={}
 user.value={username:'只读演示',role:'ADMIN',demo:true}
 location.hash='dashboard'
 refreshStores()
}
function clear(){preview(false);authenticate();user.value=null;stores.value=[];login.value={};error.value=''}
window.addEventListener('expired',()=>{clear();error.value='登录已过期，请重新登录'})
async function enter(){
 if(busy.value)return
 busy.value=true;error.value=''
 try{
 const {data}=await call(route('auth/login','post'),login.value)
 if(!data?.accessToken||!data.admin)throw Error('登录响应不完整')
 authenticate(data.accessToken);login.value={};user.value=data.admin;refreshStores()
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function leave(){
 if(user.value.demo){clear();return}
 if(!confirm('将退出该账号的全部登录，继续吗？'))return
 try{await call(route('auth/logout','post'))}catch(e){ElMessage.warning('仅已退出本页，'+e.message)}finally{clear()}
}
</script>
<template>
<div v-if="!user" class="login">
<form @submit.prevent="enter">
<div class="logo"><i/>MONO</div>
<h1>登录商家后台</h1>
<label>账号<el-input v-model="login.username" autocomplete="username" required placeholder="输入后台账号"/></label>
<label>密码<el-input v-model="login.password" autocomplete="current-password" required type="password" show-password placeholder="输入密码"/></label>
<p v-if="error" role="alert">{{error}}</p>
<el-button native-type="submit" type="primary" :loading="busy">登录 →</el-button>
<button type="button" :disabled="busy" style="width:100%;margin-top:20px;color:var(--ink-2)" @click="demoLogin">预览后台 · 只读演示数据 →</button>
</form></div>
<template v-else>
<aside class="sidebar"><a class="brand" href="#dashboard"><i/> <span>MONO</span><span class="u">商家后台</span></a>
<nav class="nav-group"><a class="nav-link" v-for="(g,i) in nav" :key="g.key" :href="'#'+g.tabs[0][0]" :aria-current="group.key===g.key?'page':null" :title="g.name"><svg class="icon" viewBox="0 0 24 24"><path :d="paths[g.key]"/></svg><span>{{g.name}}</span><span class="nav-n">0{{i+1}}</span></a></nav>
<div class="side-foot">MONO / 运营台</div></aside>
<div class="shell"><header class="top"><div class="top-left"><span class="u">运营台</span><h1>{{group.name}}</h1></div>
<div class="bar"><a href="#me">{{user.username}} · {{user.role==='ADMIN'?'管理员':'员工'}}</a><button @click="leave">退出</button></div></header>
<main class="content"><el-alert v-if="user.demo" type="warning" title="只读预览 · 以下为演示数据，未连接真实门店" :closable="false" style="margin-bottom:20px"/>
<nav class="bar tabs2"><a v-for="[p,t] in group.tabs" :key="p" :href="'#'+p" :class="{active:p===page[0]}">{{t}}</a></nav>
<Panel :key="page[0]" :op="route(page[0])"/>
</main></div>
</template></template>
