<script setup>
import {computed,inject,ref,watch} from 'vue'
import {ArrowRight,BatteryLow,Cctv,Check,ChevronRight,Clock3,Cpu,DoorOpen,Lightbulb,LockKeyhole,MapPin,RefreshCw,Users} from '@lucide/vue'
import {route} from './api.js'
import {show} from './labels.js'
import {beijing,shortName} from './dashboard.js'
import {groupDevices,deviceTypes,lowBattery,isOpen,imageSource,useStorePhotos} from './storeDevices.js'
import example1 from './store-images/store-daxuecheng-2.jpg'
import example2 from './store-images/store-jiangnan.jpg'
import example3 from './store-images/store-daxuecheng.jpg'
import './storeDevices.css'

const props=defineProps({resource:String,query:Object,rows:Array,busy:Boolean})
const emit=defineEmits(['filter','inspect'])
const {stores,allowed,viewDevices}=inject('ctx')
const devices=computed(()=>props.resource==='devices')
const storeInput=ref(props.query.storeId)
watch(()=>props.query.storeId,id=>{storeInput.value=id})
const groups=computed(()=>devices.value?groupDevices(props.rows||[],stores.value):[])
const icons=new Map([['LOCK',LockKeyhole],['CAMERA',Cctv],['LIGHT',Lightbulb],['ACCESS',DoorOpen]])
const examples=[example1,example2,example3]
const covers=useStorePhotos(()=>devices.value?[]:(props.rows||[]).map(row=>
 row.status==='DISABLED'?[]:(row.images||[]).map(key=>imageSource(row.id,key))))
const cards=computed(()=>(props.rows||[]).map((row,index)=>{
 const src=covers.value[index]
 const pos=stores.value.findIndex(store=>String(store.id)===String(row.id))
 return {row,src:src===''?examples[(pos<0?index:pos)%examples.length]:src,example:src===''}
}))
const opening=computed(()=>stores.value.length?stores.value.filter(isOpen).length:null)
const hours=r=>r.is24h?'全天营业':(r.openTime?.slice(0,5)||'—')+' – '+(r.endsNextDay?'次日 ':'')+(r.closeTime?.slice(0,5)||'—')
function report(at){
 if(!at||!Number.isFinite(Date.parse(at)))return '暂无上报'
 const time=beijing(at)
 return '上报 '+(time.slice(0,10)===beijing().slice(0,10)?time.slice(11,19):time.slice(0,16).replace('T',' '))
}
</script>

<template>
<div class="estate">
 <div class="estate-tools bar">
  <span v-if="!devices&&opening!==null" class="estate-count">{{opening}} 家营业中</span>
  <template v-if="devices">
   <el-select v-if="stores.length" class="estate-store" filterable clearable aria-label="门店" placeholder="全部门店" :model-value="query.storeId" @change="emit('filter',{storeId:$event})">
    <el-option v-for="s in stores" :key="s.id" :value="String(s.id)" :label="s.name"/>
   </el-select>
   <el-input v-else class="estate-store" clearable aria-label="门店编号" placeholder="门店编号" v-model="storeInput" maxlength="19" inputmode="numeric" @keydown.enter="$event.target.blur()" @change="emit('filter',{storeId:$event})"/>
   <el-select clearable aria-label="设备类型" placeholder="全部类型" :model-value="query.deviceType" @change="emit('filter',{deviceType:$event})">
    <el-option v-for="type in deviceTypes" :key="type" :value="type" :label="show('deviceType',type)"/>
   </el-select>
   <el-select clearable aria-label="在线状态" placeholder="全部状态" :model-value="query.onlineStatus" @change="emit('filter',{onlineStatus:$event})">
    <el-option v-for="state in ['ONLINE','OFFLINE','UNKNOWN']" :key="state" :value="state" :label="show('onlineStatus',state)"/>
   </el-select>
   <el-button :aria-pressed="!!query.low" :type="query.low?'primary':'default'" @click="emit('filter',{low:!query.low})"><Check v-if="query.low" :size="15"/>仅低电量</el-button>
   <el-button @click="emit('filter',{low:false,storeId:'',deviceType:'',onlineStatus:''})">重置</el-button>
  </template>
  <el-select v-else clearable aria-label="营业状态" placeholder="全部状态" :model-value="query.status" @change="emit('filter',{status:$event})">
   <el-option v-for="state in ['OPEN','CLOSED','DISABLED']" :key="state" :value="state" :label="state==='OPEN'?'营业中':show('status',state)"/>
  </el-select>
  <el-button circle aria-label="刷新列表" :loading="busy" @click="emit('filter')"><RefreshCw :size="15"/></el-button>
  <slot/>
 </div>
 <el-empty v-if="rows&&!rows.length&&!busy" :description="devices?'当前筛选下没有设备':'当前筛选下没有门店'"/>
 <div v-else-if="!devices" class="estate-grid">
  <article v-for="{row,src,example} in cards" :key="row.id" class="estate-card">
   <div class="estate-cover">
    <img v-if="src" :key="src" :src="src" :alt="example?'门店示例图':row.name+'封面'">
    <span v-if="example">示例图</span>
   </div>
   <div class="estate-info">
    <div class="estate-line">
     <button class="estate-name" @click="emit('inspect',row)">{{row.name}}</button>
     <span class="estate-status" :class="{positive:isOpen(row),caution:row.status==='OPEN'&&row.admissionPaused}">{{isOpen(row)?'营业中':row.status==='OPEN'?'暂停入场':show('status',row.status)}}</span>
    </div>
    <div class="estate-address"><MapPin :size="17"/>{{row.address||'—'}}</div>
    <div class="estate-meta"><span><Clock3 :size="17"/>{{hours(row)}}</span><span><Users :size="17"/>容量 {{row.capacity??'—'}} 人</span></div>
    <div class="estate-bottom">
     <span><strong>{{show('slotPriceCent',row.slotPriceCent)}}</strong> / 时段</span>
     <button v-if="allowed(route('devices'))" class="estate-link" :aria-label="'查看设备 · '+row.name" @click="viewDevices(row.id)">查看设备 <ArrowRight :size="17"/></button>
    </div>
   </div>
  </article>
 </div>
 <section v-else v-for="group in groups" :key="group.id" class="device-group">
  <h3>{{shortName(group.name)}}</h3>
  <div class="estate-grid">
   <button v-for="r in group.items" :key="r.id" class="device-card" @click="emit('inspect',r)">
    <span class="estate-line">
     <span class="device-icon"><component :is="icons.get(r.deviceType)||Cpu" :size="25" :stroke-width="1.8" aria-hidden="true"/></span>
     <span class="device-name"><strong>{{r.name}}</strong>{{show('deviceType',r.deviceType)}} · {{show('provider',r.provider)}}</span>
     <span v-if="lowBattery(r)" class="device-warning" :aria-label="'电量偏低 '+r.batteryPercent+'%'"><BatteryLow :size="18"/>{{r.batteryPercent}}%</span>
     <span v-else class="estate-status" :class="{positive:r.onlineStatus==='ONLINE'&&r.status!=='DISABLED',caution:r.onlineStatus==='OFFLINE'}">{{show('onlineStatus',r.onlineStatus||'UNKNOWN')}}</span>
    </span>
    <span class="estate-bottom">
     <span :title="show('observedAt',r.observedAt)"><template v-if="r.status==='DISABLED'">已停用 · </template><template v-if="lowBattery(r)">{{show('onlineStatus',r.onlineStatus||'UNKNOWN')}} · </template>{{report(r.observedAt)}}</span>
     <span>详情 <ChevronRight :size="16"/></span>
    </span>
   </button>
  </div>
 </section>
</div>
</template>
