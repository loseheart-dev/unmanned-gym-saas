<script setup>
import {ref,computed,provide,onMounted} from 'vue'
import {ElMessage} from 'element-plus'
import {route,authenticate,call,preview} from './api'
import SignOut from './SignOut.vue'
import {icons} from './icons'
import {menu} from './menu'
import {canAccess} from './permissions.js'
import Panel from './Panel.vue'
const user=ref(),login=ref({}),busy=ref(false),error=ref(''),stores=ref([])
const path=ref(location.hash.slice(1))
window.onhashchange=()=>path.value=location.hash.slice(1)
const allowed=o=>canAccess(user.value,o)
const nav=computed(()=>menu.map(([key,name,pages])=>({key,name,tabs:Object.entries(pages).filter(([p])=>allowed(route(p)))})).filter(g=>g.tabs.length))
const group=computed(()=>nav.value.find(g=>g.tabs.some(([p])=>p===path.value))||nav.value[0])
const page=computed(()=>group.value?.tabs.find(([p])=>p===path.value)||group.value?.tabs[0])
async function refreshStores(){
 if(allowed(route('stores')))try{stores.value=(await call(route('stores'),{page:1,pageSize:100})).data.items}catch{stores.value=[]}
}
provide('ctx',{allowed,stores,refreshStores,user})
function demoLogin(){
 preview(true)
 error.value=''
 login.value={}
 user.value={username:'店长',role:'ADMIN',demo:true}
 location.hash=import.meta.env.VITE_MONO_STUDIO==='1'&&path.value?path.value:'dashboard'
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
 try{await call(route('auth/logout','post'))}catch(e){ElMessage.warning('仅已退出本页，'+e.message)}finally{clear()}
}
if(import.meta.env.VITE_MONO_STUDIO==='1')onMounted(demoLogin)
</script>
<template>
<div v-if="!user" class="login">
<form @submit.prevent="enter">
<div class="logo"><i/>MONO</div>
<h1>登录商家后台</h1>
<label>账号<el-input v-model="login.username" autocomplete="username" required /></label>
<label>密码<el-input v-model="login.password" autocomplete="current-password" required type="password" show-password /></label>
<p v-if="error" role="alert">{{error}}</p>
<el-button native-type="submit" type="primary" :loading="busy">登录</el-button>
</form></div>
<template v-else>
<aside class="sidebar"><a class="brand" href="#dashboard"><i/> <span>MONO</span><span class="u">商家后台</span></a>
<nav class="nav-group"><a class="nav-link" v-for="g in nav" :key="g.key" :href="'#'+g.tabs[0][0]" :aria-current="group.key===g.key?'page':null" :title="g.name" :aria-label="g.name"><component :is="icons[g.key]" :size="17" :stroke-width="1.7" aria-hidden="true"/><span>{{g.name}}</span></a></nav>
</aside>
<div class="shell"><header class="top"><div class="top-left"><h1>{{group.name}}</h1></div>
<div class="bar"><a href="#me" class="profile"><span class="avatar">{{user.username?.slice(0,1).toUpperCase()}}</span>{{user.username}}<span class="muted">{{user.role==='ADMIN'?'管理员':'员工'}}</span></a>
<button v-if="user.demo" @click="leave">退出</button><SignOut v-else @confirm="leave"/></div></header>
<main class="content">
<nav class="bar tabs2"><a v-for="[p,t] in group.tabs" :key="p" :href="'#'+p" :class="{active:p===page[0]}">{{t}}</a></nav>
<Panel :key="page[0]" :op="route(page[0])"/>
</main></div>
</template></template>
