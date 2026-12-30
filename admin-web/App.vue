<script setup>
import {ref,computed,provide,onMounted,defineAsyncComponent,watch} from 'vue'
import {ElMessage} from 'element-plus'
import {route,authenticate,call,preview,desk} from './api'
import SignOut from './SignOut.vue'
import {icons} from './icons'
import {menu} from './menu'
import {canAccess} from './permissions.js'
import Panel from './Panel.vue'
import Dashboard from './Dashboard.vue'
import {readPages} from './dashboard.js'
import Insights from './Insights.vue'
import Team from './Team.vue'
import Support from './Support.vue'
import {Sun,Moon,Bell} from '@lucide/vue'
import {visiblePoll} from './visiblePoll.js'
const CampusCamera=defineAsyncComponent(()=>import('./CampusCamera.vue'))
const cameraEnabled=ref(false)
const CameraStudio=defineAsyncComponent(()=>import('./CameraStudio.vue'))
const user=ref(),login=ref({}),busy=ref(false),error=ref(''),stores=ref([])
const custom={'reports/insights':Insights,reconciliation:Insights,'merchant/credit':Insights,'merchant/credit-events':Insights,team:Team,support:Support,messages:Support}
const light=ref(localStorage.getItem('mono-theme')==='light')
watch(light,on=>{
 document.documentElement.classList.toggle('dark',!on)
 document.documentElement.classList.toggle('light',on)
 localStorage.setItem('mono-theme',on?'light':'dark')
},{immediate:true})
const urgent=ref(0),ticketTitles=ref(new Map())
let refreshTickets
function subscribeTickets(load){
 refreshTickets=load
 return ()=>{if(refreshTickets===load)refreshTickets=null}
}
async function alerts(){
 const account=user.value
 if(!allowed(route('support'))||account.demo)return
 try{
  const list=await desk('support?page=1')
  if(user.value===account){
   urgent.value=list.filter(t=>t.category==='SOS'&&t.status==='OPEN').length
   ticketTitles.value=new Map(list.map(t=>[String(t.id),t.description]))
  }
 }catch{}
}
watch(user,(account,_,cleanup)=>{
 cameraEnabled.value=false
 urgent.value=0
 ticketTitles.value=new Map()
 if(!account||account.demo)return
 // 先让当前页面发出主请求。告警和工单第一页使用同一 URL、同一个轮询周期。
 let stop
 const timer=setTimeout(()=>{
  if(allowed(route('support')))stop=visiblePoll(()=>Promise.all([alerts(),refreshTickets?.()]),12000)
  if(account.role==='ADMIN')desk('campus-camera/enabled').then(enabled=>{
   if(user.value===account)cameraEnabled.value=enabled===true
  }).catch(()=>{})
  if(account.role==='ADMIN')desk('studio/enabled').then(enabled=>{
   if(user.value===account)studioEnabled.value=enabled===true
  }).catch(()=>{})
 },0)
 cleanup(()=>{clearTimeout(timer);stop?.()})
})
const currentPath=()=>location.hash.slice(1)==='merchant/credit-events'?'merchant/credit':location.hash.slice(1)
const path=ref(currentPath())
window.onhashchange=()=>path.value=currentPath()
const studioEnabled=ref(false)
const selectedPath=computed(()=>path.value==='team'?'staff':path.value)
const allowed=o=>canAccess(user.value,o)
const nav=computed(()=>menu.map(([key,name,pages])=>({key,name,tabs:Object.entries(pages).filter(([p])=>
 p==='campus-camera'?cameraEnabled.value&&user.value?.role==='ADMIN'&&!user.value.demo:
 key==='studio'?user.value?.role==='ADMIN'&&!user.value.demo&&studioEnabled.value:allowed(route(p)))})).filter(g=>g.tabs.length))
const group=computed(()=>nav.value.find(g=>g.tabs.some(([p])=>p===selectedPath.value))||nav.value[0])
const page=computed(()=>group.value?.tabs.find(([p])=>p===selectedPath.value)||group.value?.tabs[0])
const reportPage=computed(()=>!user.value?.demo&&['dashboard','reports/insights','reports/trends','reports/traffic'].includes(page.value?.[0]))
const reportStore=ref(''),reportPeriod=ref(7)
watch(user,()=>{reportStore.value='';reportPeriod.value=7})
let storesVersion=0
async function refreshStores(completeList){
 const account=user.value,version=++storesVersion
 if(!allowed(route('stores')))return
 try{
  const list=completeList??(account.demo?(await call(route('stores'),{page:1,pageSize:100})).data.items:await readPages('stores'))
  if(account===user.value&&version===storesVersion)stores.value=list
 }catch{if(account===user.value&&version===storesVersion)stores.value=[]}
}
const deviceStore=ref('')
function viewDevices(id){
 if(!allowed(route('devices')))return
 deviceStore.value=String(id)
 location.hash='devices'
}
watch([path,user],([page,account])=>{if(page!=='devices'||!account)deviceStore.value=''})
provide('ctx',{allowed,viewDevices,ticketTitles,stores,refreshStores,user,studioEnabled,subscribeTickets,alerts})
function demoLogin(){
 preview(true)
 error.value=''
 login.value={}
 user.value={username:'店长',role:'ADMIN',demo:true}
 location.hash=import.meta.env.VITE_MONO_STUDIO==='1'&&path.value?path.value:'dashboard'
 refreshStores()
}
function clear(){studioEnabled.value=false;preview(false);user.value=null;stores.value=[];login.value={};error.value=''}
window.addEventListener('expired',()=>{clear();error.value='登录已过期，请重新登录'})
async function enter(){
 if(busy.value)return
 const username=login.value.username?.trim()
 if(!username){error.value='请输入账号';return}
 if(!login.value.password?.trim()){error.value='请输入密码';return}
 busy.value=true;error.value=''
 try{
 const {data}=await call(route('auth/login','post'),{username,password:login.value.password})
 if(!data?.accessToken||!data.admin)throw Error('登录服务暂时不可用，请稍后重试')
 authenticate(data.accessToken)
 login.value={};user.value=data.admin;refreshStores()
 }catch(e){error.value=e.message}finally{busy.value=false}
}
async function leave(){
 const account=user.value
 if(account.demo){clear();return}
 try{await call(route('auth/logout','post'))}
 catch(e){if(user.value===account)ElMessage.warning('仅已退出本页，'+e.message)}
 finally{if(user.value===account)clear()}
}
if(import.meta.env.VITE_MONO_STUDIO==='1')onMounted(demoLogin)
</script>
<template>
<div v-if="!user" class="login">
<form novalidate @submit.prevent="enter" @input="error=''">
<div class="logo"><i/>MONO</div>
<h1>登录商家后台</h1>
<label>账号<el-input v-model="login.username" autocomplete="username" maxlength="64" required /></label>
<label>密码<el-input v-model="login.password" autocomplete="current-password" required type="password" show-password /></label>
<p v-if="error" role="alert">{{error}}</p>
<el-button native-type="submit" type="primary" :loading="busy">登录</el-button>
</form></div>
<Dashboard v-else-if="reportPage" :nav="nav" :tabs="group.tabs" :page="page[0]" :urgent="urgent" v-model:light="light" v-model:store="reportStore" v-model:period="reportPeriod" @leave="leave"/>
<template v-else>
<aside class="sidebar"><a class="brand" href="#dashboard"><i/> <span>MONO</span><span class="u">商家后台</span></a>
<nav class="nav-group"><a class="nav-link" v-for="g in nav" :key="g.key" :href="'#'+g.tabs[0][0]" :aria-current="group.key===g.key?'page':null" :title="g.name" :aria-label="g.name"><component :is="icons[g.key]" :size="17" :stroke-width="1.7" aria-hidden="true"/><span>{{g.name}}</span></a></nav>
</aside>
<div class="shell"><header class="top"><div class="top-left"><h1>{{group.name}}</h1></div>
<div class="bar">
<a v-if="urgent" class="urgency" href="#support"><Bell :size="15"/>现场求助 {{urgent}}</a>
<button class="theme" :aria-label="light?'切换深色':'切换浅色'" @click="light=!light"><component :is="light?Moon:Sun" :size="17"/></button>
<a href="#me" class="profile"><span class="avatar">{{user.username?.slice(0,1).toUpperCase()}}</span>{{user.username}}<span class="muted">{{user.role==='ADMIN'?'管理员':'员工'}}</span></a>
<button v-if="user.demo" @click="leave">退出</button><SignOut v-else @confirm="leave"/></div></header>
<main class="content">
<nav class="bar tabs2"><a v-for="[p,t] in group.tabs" :key="p" :href="'#'+p" :class="{active:p===page[0]}">{{t}}</a></nav>
<template v-if="page[0]==='staff'">
<div class="bar"><a href="#staff" :class="{signal:path!=='team'}">员工账号</a><a href="#team" :class="{signal:path==='team'}">岗位与门店</a></div>
<Team v-if="path==='team'"/><Panel v-else :op="route('staff')"/>
</template>
<component v-else-if="custom[page[0]]" :is="custom[page[0]]" :key="page[0]" :path="page[0]"/>
<CampusCamera v-else-if="page[0]==='campus-camera'&&cameraEnabled"/>
<CameraStudio v-else-if="group.key==='studio'" :stores="stores" :tab="page[0]"/>
<Panel v-else :key="page[0]" :op="route(page[0])" :ids="page[0]==='devices'&&deviceStore?{storeId:deviceStore}:reportStore&&['reports/occupancy','reports/daily'].includes(page[0])?{storeId:reportStore}:{}"/>
</main></div>
</template></template>
