<script setup>
import { collect } from '../history.mjs'
import { ref, computed } from 'vue'
import { onShow,onHide,onUnload,onPullDownRefresh } from '@dcloudio/uni-app'
import { request as api,token,save,demo } from '../api'
import { dateKey,stamp,hm,money,clock } from '../time.mjs'

const tabs={today:'今天',venues:'场',cards:'卡',me:'我'}
const titles={venue:'选时段',confirm:'确认预约',paid:'预约成功',cancel:'取消预约',door:'到场开门',session:'计时中',bill:'账单详情',bills:'全部账单',profile:'资料与隐私',orders:'我的预约',card:'会员卡详情',ledger:'流水明细'}
const labels={PENDING_PAYMENT:'待支付',RESERVED:'已预约',IN_USE:'使用中',FINISHED:'已完成',CANCEL_PENDING:'取消中',CANCELLED:'已取消',NO_SHOW:'爽约',NO_SHOW_PENDING:'待核实',ACTIVE:'生效中',FROZEN:'已冻结',REFUNDED:'已退款',EXPIRED:'已过期',IN_STORE:'在场',LEFT:'已离场',SETTLED:'已结清',NOT_READY:'待结算',PENDING:'处理中',SUCCEEDED:'已成功',FAILED:'失败',PAYMENT_DUE:'待补缴',REFUND_PENDING:'退款中'}
const label=s=>labels[s]||s
const page=ref(token()?'today':'login'), busy=ref(false), error=ref(''), now=ref(Date.now())
const phoneMode=ref(false),phone=ref(''),sms=ref(''),challenge=ref(''),until=ref(0)
const wait=computed(()=>Math.max(0,Math.ceil((until.value-now.value)/1000)))
const stores=ref([]),store=ref({}),details=ref({}),slots=ref([]),day=ref(dateKey()),last=ref(''),slot=ref({})
const orders=ref([]),order=ref({}),visits=ref([]),visit=ref({}),bill=ref({}),op=ref({}),access=ref({})
const cards=ref([]),card=ref({}),wallet=ref({}),products=ref([]),channel=ref('MOCK'),merchant=ref('')
const rows=ref([]),source=ref(''),profile=ref({}),nickname=ref(''),reason=ref(''),progress=ref('')
const next=computed(()=>orders.value.filter(o=>['RESERVED','PENDING_PAYMENT'].includes(o.status)).sort((a,b)=>Date.parse(a.startAt)-Date.parse(b.startAt))[0])
const current=computed(()=>visits.value.find(v=>v.status==='IN_STORE'))
const usable=computed(()=>cards.value.filter(c=>c.merchantId===store.value.merchantId && c.status==='ACTIVE' && !c.isExpired && c.remainingCount!==0))
const days=computed(()=>Array.from({length:7},(_,i)=>dateKey(now.value+i*86400000)).filter(d=>!last.value||d<=last.value))
const merchants=computed(()=>stores.value.filter((s,i,a)=>a.findIndex(x=>x.merchantId===s.merchantId)===i))
const parent={venue:'venues',confirm:'venue',paid:'today',cancel:'orders',door:'today',session:'today',bill:'bills',bills:'me',orders:'me',profile:'me',card:'cards',ledger:'cards'}
const ask=(title,content)=>new Promise(resolve=>uni.showModal({title,content,success:r=>resolve(r.confirm),fail:()=>resolve(false)}))
const notice=title=>uni.showToast({title,icon:'none'})
async function run(fn){
  if(busy.value) return
  busy.value=true
  error.value=''
  try {await fn()} catch(e){
    if(!token()) page.value='login'
    error.value=e.message||e.errMsg||'操作未完成'
    uni.pageScrollTo({scrollTop:0,duration:0})
  } finally {busy.value=false}
}
const all=path=>collect(api,path)
let chosenProduct=null
function detail(p,id='',m=''){
  if(busy.value) return
  uni.navigateTo({url:'/pages/details?p='+p+'&id='+encodeURIComponent(id)+'&merchant='+encodeURIComponent(m),
    events:{choose:x=>{chosenProduct=x}}})
}
const phoneEnabled=import.meta.env.VITE_PHONE_BINDING==='true'
function linkPhone(code){
  if(!code){notice('未获得手机号授权');return}
  run(async()=>{
    profile.value=await api('/me/phone-binding',{phoneCode:code})
    notice('已绑定')
  })
}
const passwordCredential=computed(()=>access.value.credentials?.find(c=>
  c.credentialType==='TEMP_PASSWORD'&&c.observedStatus==='ACTIVE'&&c.generation===c.observedGeneration&&
  (demo||c.windows?.some(win=>Date.parse(win.validFrom)<=now.value&&Date.parse(win.validTo)>now.value))))
const password=ref('')
let clearTimer
function conceal(){
  clearTimeout(clearTimer)
  password.value=''
}
function reveal(){
  run(async()=>{
    const c=passwordCredential.value
    if(!c||!await ask('查看临时密码','请确认周围安全，密码将在 15 秒内自动隐藏。')) return
    const result=await api('/access-credentials/'+c.id+'/secret',{})
    const ttl=Math.min(15000,Date.parse(result.validTo)-Date.now())
    if(page.value!=='door'||!visible||!(ttl>0)||!result.password) return
    password.value=result.password
    clearTimer=setTimeout(conceal,ttl)
  })
}
function changeDate(e){run(()=>loadSlots(e.detail.value))}
async function loadSlots(d){
  slots.value=[]
  day.value=d
  const r=await api('/stores/'+store.value.id+'/slots?date='+d)
  last.value=r.lastBookableDate
  slots.value=r.items.map(s=>({...s,disabled:s.bookable===false||s.status!=='OPEN'||!s.remaining||Date.parse(s.endAt)<=Date.now()}))
}
async function catalog(id){
  merchant.value=id
  products.value=[]
  if(id) products.value=await all('/merchants/'+id+'/card-products')
}
async function show(p){
  conceal()
  page.value=p
  uni.pageScrollTo({scrollTop:0,duration:0})
  if(['today','venues','cards'].includes(p)) stores.value=await all('/stores')
  if(p==='today'){
    ;[orders.value,visits.value]=await Promise.all([all('/orders'),all('/visits')])
    store.value=stores.value.find(s=>s.id===next.value?.storeId)||stores.value[0]||{}
    slots.value=[]
    if(store.value.id){
      await loadSlots(dateKey())
      if(!current.value){
        const r=await api('/visits/current?storeId='+store.value.id)
        if(r.visit) visits.value.unshift(r.visit)
      }
    }
  }
  if(p==='venue'){
    details.value={}
    slots.value=[]
    details.value=await api('/stores/'+store.value.id)
    await loadSlots(day.value)
  }
  if(p==='confirm'||p==='cards'){
    ;[cards.value,wallet.value]=await Promise.all([all('/member-cards'),api('/wallet')])
    if(p==='cards') await catalog(merchant.value||stores.value[0]?.merchantId)
  }
  if(p==='orders') orders.value=await all('/orders')
  if(p==='bills') visits.value=await all('/visits')
  if(p==='card'){
    progress.value=''
    card.value=await api('/member-cards/'+card.value.id)
    if(card.value.refundRequestedAt||card.value.status==='REFUND_PENDING'){
      const r=await api('/member-cards/'+card.value.id+'/refund-request')
      progress.value=r.reviewTaskId?'审核中 · '+r.reviewTaskId:label(r.card.status)
    }
  }
  if(p==='ledger') rows.value=await all(source.value)
  if(['door','paid','cancel'].includes(p)){
    order.value=await api('/orders/'+order.value.id)
    if(p!=='cancel') access.value=await api('/orders/'+order.value.id+'/access')
  }
  if(p==='session'||p==='bill'){
    const path='/visits/'+visit.value.id
    visit.value=await api(path)
    bill.value=await api(path+'/settlement')
    if(p==='session' && visit.value.exitAt) page.value='bill'
    const oid=visit.value.lastOrderId||visit.value.orderId
    order.value=oid?await api('/orders/'+oid):{}
  }
  if(p==='me'||p==='profile'){
    profile.value=await api('/me')
    nickname.value=profile.value.nickname||''
  }
}
function go(p,item){
  run(async()=>{
    if(p==='venue'){store.value=item||store.value;day.value=dateKey();last.value=''}
    if(p==='confirm'){cards.value=[];wallet.value={};slot.value=item;order.value={};channel.value='MOCK'}
    if(p==='cancel'||p==='door'){order.value=item;reason.value='';op.value={};access.value={}}
    if(p==='session'||p==='bill'){visit.value=item;bill.value={};order.value={}}
    if(p==='card'){card.value=item;reason.value=''}
    if(p==='ledger'){source.value=item;rows.value=[]}
    await show(p)
  })
}
let timer
let visible=false
function stop(){visible=false;conceal();clearInterval(timer)}
onHide(stop)
onUnload(stop)
onShow(()=>{
  stop()
  visible=true
  now.value=Date.now()
  timer=setInterval(()=>now.value=Date.now(),1000)
  if(chosenProduct){const product=chosenProduct;chosenProduct=null;purchase(product);return}
  if(tabs[page.value]||page.value==='session') run(()=>show(page.value))
})
onPullDownRefresh(()=>run(()=>show(page.value)).finally(()=>uni.stopPullDownRefresh()))
function sendCode(){
  run(async()=>{
    if(!/^1[3-9]\d{9}$/.test(phone.value)) throw Error('请输入 11 位手机号')
    const r=await api('/auth/phone-challenges',{phone:'+86'+phone.value})
    challenge.value=r.challengeId
    until.value=Date.now()+r.resendAfterSeconds*1000
    notice('验证码已发送')
  })
}
function login(){
  run(async()=>{
    let result
    if(phoneMode.value){
      if(!challenge.value||!/^\d{6}$/.test(sms.value)) throw Error('请获取并输入六位验证码')
      result=await api('/auth/phone-login',{challengeId:challenge.value,smsCode:sms.value})
    }else{
      const code=demo?'demo':(await uni.login({provider:'weixin'})).code
      if(!code) throw Error('微信授权未完成')
      result=await api('/auth/wechat-login',{code})
    }
    save(result.accessToken)
    sms.value=phone.value=challenge.value=''
    await show('today')
  })
}
function logout(){
  run(async()=>{
    if(!await ask('退出登录','将退出该账号的全部登录设备。')) return
    await api('/auth/logout',{})
    save('')
    uni.reLaunch({url:'/pages/index'})
  })
}
function bind(){
  run(async()=>{
    if(!profile.value.phoneVerified) return
    if(profile.value.phoneVerified && !await ask('解绑手机号','确认解除当前绑定？')) return
    profile.value=await api('/me/phone-binding',{},'DELETE')
  })
}
function rename(){
  run(async()=>{
    if(!nickname.value.trim()) throw Error('请输入昵称')
    profile.value=await api('/me',{nickname:nickname.value.trim()},'PATCH')
    notice('已保存')
  })
}
function pay(pending){
  run(async()=>{
    if(pending){order.value=pending;channel.value='MOCK'}
    if(!order.value.id){
      if(!['WALLET','MOCK'].includes(channel.value)&&!usable.value.some(c=>c.id===channel.value)) throw Error('请重新选择支付方式')
      const c=usable.value.find(x=>x.id===channel.value)
      const data=c?{benefitType:c.cardType,memberCardId:c.id}:{benefitType:'TIME_FEE'}
      order.value=await api('/orders',{slotId:slot.value.id,...data})
    }
    const o=order.value
    const byCard=o.benefitType!=='TIME_FEE'
    const r=await api('/orders/'+o.id+(byCard?'/benefit-confirmation':'/mock-payment'),byCard?{}:{channel:channel.value})
    order.value=r.order
    await show('paid')
  })
}
function cancel(){
  run(async()=>{
    await api('/orders/'+order.value.id+'/cancellation',{reason:reason.value.trim()||'个人行程调整'})
    await show('orders')
  })
}
async function poll(){
  for(let i=0;i<8 && !op.value.canConfirmEntry && !op.value.retryAllowed;i++){
    await new Promise(resolve=>setTimeout(resolve,1200))
    op.value=await api('/device-operations/'+op.value.id)
  }
}
function scan(){
  run(async()=>{
    const scanCode=demo?'demo':(await uni.scanCode({onlyFromCamera:true})).result.trim()
    if(!/^[A-Za-z0-9_-]+$/.test(scanCode)) throw Error('请扫描门店入口码')
    const point=await api('/access-points/'+encodeURIComponent(scanCode))
    if(!demo && point.storeId!==order.value.storeId) throw Error('该入口与预约门店不符')
    op.value=await api('/orders/'+order.value.id+'/open-requests',{scanCode})
    await poll()
  })
}
function enter(){
  run(async()=>{
    if(!op.value.canConfirmEntry) return
    visit.value=await api('/visits',{orderId:order.value.id,operationId:op.value.id})
    await show('session')
  })
}
function finish(){
  run(async()=>{
    if(!await ask('结束训练','请确认已离开场馆，结束后将生成账单。')) return
    const r=await api('/visits/'+visit.value.id+'/finish',{})
    visit.value=r.visit
    bill.value=r.settlement||{}
    await show('bill')
  })
}
function settle(){
  run(async()=>{
    if(!await ask('模拟补缴',money(bill.value.remainingCent))) return
    await api('/visits/'+visit.value.id+'/mock-overtime-payment',{})
    await show('bill')
  })
}
function purchase(x){
  run(async()=>{
    if(!await ask(x.name,'创建购卡订单 · '+money(x.priceCent))) return
    card.value=await api('/member-cards',{productId:x.id})
    await show('card')
  })
}
function cardAction(action){
  run(async()=>{
    const url='/member-cards/'+card.value.id+'/'
    let title=action==='mock-payment'?'确认模拟支付':'取消购卡'
    let message=money(card.value.purchaseAmountCent)
    if(action==='refund-request'){
      const r=await api(url+'refund-eligibility')
      if(r.blockingOrderIds?.length) throw Error('请先处理关联预约')
      title='提交退卡申请'
      message=r.selfServiceAllowed?'最高可退 '+money(r.maxRefundCent):'该卡需转人工审核，确认提交申请？'
    }
    if(!await ask(title,message)) return
    await api(url+action,action==='mock-payment'?{}:{reason:reason.value.trim()||'个人计划调整'})
    await show('card')
  })
}
</script>

<template>
<view class="shell" :class="{login:page==='login'}">
  <view class="flex head" v-if="tabs[page]">
    <view class="brand"><text class="mark"/> MONO</view>
    <text class="muted">{{stamp(now).slice(0,5).replace('-',' / ')}}</text>
  </view>
  <view class="flex head" v-else-if="page!=='login'">
    <view class="back" @tap="run(()=>show(parent[page]))">‹</view>
    <text>{{titles[page]}}</text>
    <text class="muted" @tap="go('today')">首页</text>
  </view>
  <view v-if="demo" class="demo">本地演示 · 数据仅保存在本机</view>
  <view v-if="error" class="warning" @tap="run(()=>show(page))">{{error}}　·　点此刷新</view>
  <view v-if="busy" class="loading"/>
  <template v-if="page==='login'">
    <view class="mark large"/>
    <view class="logo">MONO</view>
    <view class="sub">一个人，整座场</view>
    <view class="rule"/>
    <template v-if="phoneMode">
      <input type="number" maxlength="11" v-model="phone" placeholder="手机号码" @input="challenge=''"/>
      <view class="flex">
        <input type="number" maxlength="6" v-model="sms" placeholder="短信验证码"/>
        <button class="small line" :disabled="wait>0" @tap="sendCode">{{wait?wait+' 秒':'获取验证码'}}</button>
      </view>
    </template>
    <button @tap="login">{{demo?'进入演示':phoneMode?'验证并登录':'微信一键登录'}}</button>
    <button v-if="!demo" class="line" @tap="phoneMode=!phoneMode">{{phoneMode?'微信登录':'手机号登录'}}</button>
  </template>
  <template v-if="page==='today'">
    <view class="cap">{{current?'In session':'Next session'}}</view>
    <template v-if="current">
      <view class="hero">{{clock(now-Date.parse(current.entryAt))}}</view>
      <button @tap="go('session',current)">查看训练</button>
    </template>
    <template v-else-if="next">
      <view class="hero">{{hm(next.startAt)}}<text class="dim"> — {{hm(next.endAt)}}</text></view>
      <view class="flex">
        <view><text class="signal">● </text>{{stamp(next.startAt).slice(0,5)}} · {{next.storeName}}</view>
        <button class="small" v-if="next.status==='RESERVED'" @tap="go('door',next)">开门</button>
        <button class="small" v-else @tap="go('orders')">待支付</button>
      </view>
      <text class="muted" @tap="go('cancel',next)">取消预约</text>
    </template>
    <view v-else class="title">暂无预约</view>
    <template v-if="store.id">
      <view class="rule"/>
      <view class="flex sub"><text>今天 · {{store.name}}</text><text>在场 {{store.estimatedOccupancy??'—'}}</text></view>
      <view class="rail">
        <view v-for="s in slots" :key="s.id" class="bar" :class="{off:s.disabled}" @tap="!s.disabled && go('confirm',s)">
          <view class="fill" :style="{height:(100*s.remaining/(s.capacity||1))+'%'}"/>
        </view>
      </view>
      <view class="flex muted"><text>{{slots.length?hm(slots[0].startAt):'暂无时段'}}</text><text>余位分布</text><text>{{slots.length?hm(slots[slots.length-1].endAt):''}}</text></view>
      <button @tap="go('venue',store)">选时段</button>
    </template>
    <view class="rule"/>
    <view class="flex"><text class="cap">Venues</text><text class="sub" @tap="go('venues')">全部场馆 ›</text></view>
  </template>
  <template v-if="page==='venues'||page==='today'">
    <view v-if="page==='venues'" class="big">{{stores.length}} 家场馆</view>
    <view v-for="s in stores" :key="s.id" class="row" @tap="go('venue',s)">
      <image v-if="demo" class="thumb" mode="aspectFill" :src="s.id==='1'?'/static/store-daxuecheng.jpg':'/static/store-jiangnan.jpg'"/>
      <view class="grow">{{s.name}}<view class="muted">{{s.address}}</view></view>
      <view>{{money(s.slotPriceCent)}}　›</view>
    </view>
    <view v-if="!stores.length&&!busy" class="empty">暂无营业门店</view>
  </template>
  <template v-if="page==='venue'">
    <image v-if="demo||details.images?.length" class="cover" mode="aspectFill" :src="demo?(store.id==='1'?'/static/store-daxuecheng.jpg':'/static/store-jiangnan.jpg'):details.images[0]"/>
    <view class="big">{{store.name}}</view>
    <view class="sub">{{store.address}}</view>
    <view class="muted">{{details.description}}</view>
    <picker v-if="last" mode="date" :start="dateKey(now)" :end="last" :value="day" @change="changeDate">
      <view class="sub">{{day}} · 切换日期 ›</view>
    </picker>
    <view class="dates">
      <view class="date" v-for="(d,i) in days" :class="{chosen:d===day}" :key="d" @tap="run(()=>loadSlots(d))">{{i===0?'今天':d.slice(5).replace('-','/')}}</view>
    </view>
    <view v-if="details.admissionPaused" class="warning">{{details.pauseReason||'暂停入场'}}</view>
    <view v-if="!slots.length&&!busy" class="empty">当天暂无排期</view>
    <view class="grid">
      <view v-for="s in slots" :key="s.id" class="tile" :class="{off:s.disabled||details.admissionPaused}" @tap="!details.admissionPaused&&!s.disabled&&go('confirm',s)">
        <view>{{hm(s.startAt)}} – {{hm(s.endAt)}}</view>
        <view class="flex muted"><text>{{money(s.priceCent)}}</text>{{s.disabled?(s.remaining?'不可约':'已满'):'余 '+s.remaining}}</view>
      </view>
    </view>
  </template>
  <template v-if="page==='confirm'">
    <view class="cap">Booking</view>
    <view class="big">{{store.name}}</view>
    <view>{{stamp(slot.startAt)}} – {{hm(slot.endAt)}}</view>
    <view class="rule"/>
    <view class="sub">支付方式</view>
    <view v-if="!order.memberCardId">
      <view class="row" @tap="channel='MOCK'">模拟支付 <text>{{channel==='MOCK'?'●':'○'}}</text></view>
      <view class="row" @tap="channel='WALLET'">钱包 · {{money(wallet.balanceCent)}} <text>{{channel==='WALLET'?'●':'○'}}</text></view>
    </view>
    <view v-for="c in usable" :key="c.id">
      <view v-if="!order.id||order.memberCardId===c.id" class="row" @tap="channel=c.id">{{c.productSnapshot.name}} · {{c.remainingCount==null?'月卡':c.remainingCount+' 次'}} <text>{{channel===c.id?'●':'○'}}</text></view>
    </view>
    <view class="big">{{['MOCK','WALLET'].includes(channel)?money(slot.priceCent):'使用卡权益'}}</view>
    <button @tap="pay()">{{order.id?'继续支付':'确认预约'}}</button>
    <button v-if="order.id" class="line" @tap="go('cancel',order)">取消待支付订单</button>
  </template>
  <template v-if="page==='paid'||page==='cancel'||page==='door'">
    <view class="cap">{{label(order.status)}} · {{order.orderNo}}</view>
    <view class="big">{{order.storeName}}</view>
    <view>{{stamp(order.startAt)}} — {{hm(order.endAt)}}</view>
    <view class="rule"/>
    <template v-if="page==='cancel'">
      <view class="sub">取消和退款进度以门店规则及订单状态为准。</view>
      <input v-model="reason" maxlength="200" placeholder="取消原因（默认个人行程调整）"/>
      <button class="line" @tap="cancel">确认取消预约</button>
      <button @tap="go('today')">保留预约</button>
    </template>
    <template v-else-if="page==='paid'">
      <view class="title">预约成功</view>
      <view class="sub">通行截止 {{stamp(access.authorizedEndAt)}}</view>
      <button @tap="go('door',order)">到场开门</button>
      <button class="line" @tap="go('today')">返回今天</button>
    </template>
    <template v-else>
      <view v-if="passwordCredential" class="block">
        <view v-if="password" class="title" @tap="conceal">{{password}}</view>
        <button v-else class="line" @tap="reveal">{{demo?'查看模拟密码':'查看临时密码'}}</button>
        <view class="muted" v-if="password">点击隐藏 · 最长显示 15 秒</view>
      </view>
      <view class="ring" :class="{green:op.canConfirmEntry}">{{op.canConfirmEntry?'已响应':'到场'}}</view>
      <view class="sub">{{op.message||label(op.status)||access.unavailableReason||'请到达场馆后扫描入口二维码'}}</view>
      <button v-if="op.canConfirmEntry" @tap="enter">我已入场，开始计时</button>
      <button v-else-if="op.id&&!op.retryAllowed" @tap="run(poll)">查询开门结果</button>
      <button v-else :disabled="!demo && !access.canRequestOpen" @tap="scan">{{demo?'模拟扫码开门':'扫码开门'}}</button>
    </template>
  </template>
  <template v-if="page==='session'||page==='bill'">
    <view class="cap">{{order.storeName||visit.storeName||visit.visitNo}}</view>
    <view class="hero">{{clock((visit.exitAt?Date.parse(visit.exitAt):now)-Date.parse(visit.entryAt))}}</view>
    <view class="sub">{{stamp(visit.entryAt)}} — {{visit.exitAt?hm(visit.exitAt):'训练中'}}</view>
    <view class="row">授权截止 <text>{{stamp(visit.authorizedEndAt)}}</text></view>
    <view v-if="bill.baseUsageCent!=null" class="row">实际使用费 <text>{{money(bill.baseUsageCent)}}</text></view>
    <view class="row">预约预付 <text>{{money(bill.basePaidCent??order.baseAmountCent)}}</text></view>
    <view class="row">超时 {{bill.overtimeMinutes||0}} 分钟 <text>{{money(bill.overtimeAmountCent)}}</text></view>
    <view class="row" v-if="bill.refundCent">应退 <text>{{money(bill.refundCent)}}</text></view>
    <view class="row">{{page==='session'?'预估待补缴':'待补缴'}} <text>{{money(bill.remainingCent)}}</text></view>
    <view class="sub">{{label(bill.status)}} {{bill.reviewRequired?'· 待复核':''}}</view>
    <view v-if="page==='bill'" class="row" @tap="detail('versions',visit.id)">结算修订记录 <text>›</text></view>
    <button v-if="page==='session'" @tap="finish">结束锻炼并结算</button>
    <button v-else-if="bill.remainingCent>0&&!bill.isEstimate&&!bill.reviewRequired&&bill.status==='PAYMENT_DUE'" @tap="settle">模拟补缴</button>
    <button v-else @tap="go('today')">回到今天</button>
  </template>
  <template v-if="page==='orders'">
    <view v-for="o in orders" :key="o.id" class="block">
      <view class="flex">{{o.storeName}}<text class="signal">{{label(o.status)}}</text></view>
      <view class="sub">{{stamp(o.startAt)}} — {{hm(o.endAt)}} · {{money(o.baseAmountCent)}}</view>
      <view class="flex">
        <button class="small line" v-if="['RESERVED','PENDING_PAYMENT'].includes(o.status)" @tap="go('cancel',o)">取消预约</button>
        <button class="small" v-if="o.status==='PENDING_PAYMENT'" @tap="pay(o)">{{o.benefitType==='TIME_FEE'?'模拟支付':'确认用卡'}}</button>
        <button class="small" v-if="o.status==='RESERVED'" @tap="go('door',o)">开门</button>
      </view>
    </view>
    <view class="empty" v-if="!orders.length">暂无预约</view>
  </template>
  <template v-if="page==='bills'">
    <view class="row" v-for="v in visits" :key="v.id" @tap="go(v.exitAt?'bill':'session',v)">
      <view>{{v.storeName||v.visitNo}}<view class="muted">{{stamp(v.entryAt)}} — {{hm(v.exitAt)}}</view></view>{{label(v.status)}} ›
    </view>
    <view class="empty" v-if="!visits.length">暂无到店记录</view>
  </template>
  <template v-if="page==='cards'">
    <view class="cap">Wallet · 模拟余额</view>
    <view class="hero">{{money(wallet.balanceCent)}}</view>
    <view class="flex sub"><text @tap="go('ledger','/wallet/ledger')">余额流水 ›</text><text @tap="go('ledger','/payments')">收退款记录 ›</text></view>
    <view class="rule"/>
    <view class="title">我的卡</view>
    <view v-for="c in cards" :key="c.id" class="block pass" @tap="go('card',c)">
      <view class="flex">{{c.productSnapshot.name}} <text class="sub">{{label(c.status)}} ›</text></view>
      <view class="big">{{c.remainingCount==null?'月卡':c.remainingCount+' 次'}}</view>
      <view class="muted">{{c.validTo?'有效期至 '+stamp(c.validTo):money(c.purchaseAmountCent)}}</view>
    </view>
    <view v-if="!cards.length" class="empty">还没有会员卡</view>
    <view class="title">购买新卡</view>
    <view class="flex">
      <text v-for="m in merchants" :key="m.merchantId" :class="merchant===m.merchantId?'signal':'sub'" @tap="run(()=>catalog(m.merchantId))">{{m.merchantName}}</text>
    </view>
    <view class="row" v-for="x in products" :key="x.id" @tap="detail('product',x.id,merchant)">
      <view>{{x.name}}<view class="muted">有效期 {{x.validDays}} 天</view></view>{{money(x.priceCent)}} ＋
    </view>
    <view class="empty" v-if="!products.length">暂无在售卡</view>
  </template>
  <template v-if="page==='card'">
    <view class="cap">{{label(card.status)}}</view>
    <view class="big">{{card.productSnapshot?.name}}</view>
    <view class="row">购卡金额 {{money(card.purchaseAmountCent)}}</view>
    <view class="row" @tap="go('ledger','/member-cards/'+card.id+'/ledger')">权益流水 ›</view>
    <view v-if="progress" class="sub">退卡进度 · {{progress}}</view>
    <button v-if="card.status==='PENDING_PAYMENT'" @tap="cardAction('mock-payment')">确认模拟支付</button>
    <input v-if="['PENDING_PAYMENT','ACTIVE','FROZEN'].includes(card.status)" v-model="reason" placeholder="取消或退卡原因（选填）"/>
    <button class="line" v-if="card.status==='PENDING_PAYMENT'" @tap="cardAction('cancellation')">取消购卡</button>
    <button class="line" v-if="['ACTIVE','FROZEN'].includes(card.status)" @tap="cardAction('refund-request')">查询资格并申请退卡</button>
  </template>
  <template v-if="page==='ledger'">
    <view class="row" v-for="r in rows" :key="r.id" @tap="source==='/payments'&&detail('payment',r.id)">
      <view>{{r.reason||({RECEIPT:'支付',REFUND:'退款',BOOKING_DEBIT:'预约扣款',BOOKING_REFUND:'预约退款'})[r.kind]||r.kind||'权益变动'}}<view class="muted">{{stamp(r.createdAt||r.completedAt)}} {{label(r.status)}}</view></view>
      <text v-if="source==='/payments'">详情 ›</text>
      {{r.countDelta!=null?r.countDelta+' 次':money(r.deltaCent??r.amountCent)}}
    </view>
    <view class="empty" v-if="!rows.length">暂无流水</view>
  </template>
  <template v-if="page==='me'||page==='profile'">
    <view class="cap">Member</view>
    <view class="big">{{profile.nickname||'MONO 会员'}}</view>
    <view class="sub">{{profile.phoneMasked||(profile.phoneVerified?'已绑定手机号':'未绑定手机号')}}</view>
    <view class="rule"/>
    <template v-if="page==='me'">
      <view class="row" @tap="go('orders')">我的预约 <text>›</text></view>
      <view class="row" @tap="go('bills')">全部账单 <text>›</text></view>
      <view class="row" @tap="detail('history')">月度账单 <text>›</text></view>
      <view class="row" @tap="detail('relations')">商家与信用 <text>›</text></view>
      <view class="row" @tap="detail('faces')">人脸通行 <text>›</text></view>
      <view class="row" @tap="go('profile')">资料与隐私 <text>›</text></view>
    </template>
    <template v-else>
      <view class="sub">昵称</view>
      <input v-model="nickname" maxlength="64" placeholder="输入昵称"/>
      <button @tap="rename">保存昵称</button>
      <template v-if="demo||phoneEnabled||profile.phoneVerified">
        <button class="line" v-if="profile.phoneVerified" @tap="bind()">解绑手机号</button>
        <button class="line" v-else-if="demo" @tap="linkPhone('demo')">模拟绑定手机号</button>
        <button class="line" v-else open-type="getPhoneNumber" @getphonenumber="linkPhone($event.detail.code)">授权绑定手机号</button>
      </template>
      <view class="muted" v-else>当前服务暂未开放真实手机号绑定</view>
    </template>
    <button class="line" @tap="logout">退出登录</button>
  </template>
  <view class="tabs" v-if="tabs[page]">
    <view v-for="(name,k) in tabs" :key="k" class="tab" :class="{active:k===page}" @tap="go(k)">
      <view class="icon" :class="k"/>{{name}}
    </view>
  </view>
</view>
</template>
<style src="./mono.css"></style>
