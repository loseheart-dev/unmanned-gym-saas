<script setup>
import {computed} from 'vue'
import {dateKey,hm} from '../time.mjs'
import {cardState} from '../member.mjs'
const props=defineProps({card:Object,now:Number,merchant:String,stores:Number,status:String,detail:Boolean})
defineEmits(['open','book'])
const total=computed(()=>props.card.totalCount||props.card.productSnapshot?.totalCount)
const active=computed(()=>cardState(props.card,props.now)==='ACTIVE')
const days=computed(()=>Math.ceil((Date.parse(props.card.validTo)-props.now)/86400000))
const expiry=computed(()=>{
  if(!props.card.validTo)return ''
  const d=dateKey(props.card.validTo)
  return props.detail?d+' '+hm(props.card.validTo):d.slice(0,4)===dateKey(props.now).slice(0,4)?d.slice(5).replace('-','/') : d.replace(/-/g,'/')
})
</script>
<template>
  <view class="pass" :class="{live:active,detail}" :role="detail?'text':'button'" @tap="!detail && $emit('open')">
    <view class="orbit"/>
    <view class="spread">
      <text class="issuer">{{merchant||'MONO'}}</text>
      <text>{{active&&days<=7?'即将到期':status}}{{detail?'':'  ›'}}</text>
    </view>
    <view class="product">{{card.productSnapshot?.name||card.productName||'会员卡'}}</view>
    <view v-if="card.cardType!=='MONTH_CARD'&&card.remainingCount!=null" class="balance-line">剩余 <text class="number">{{card.remainingCount}}</text> 次{{total?' / 共 '+total+' 次':''}}</view>
    <view v-else-if="active&&days>0" class="balance-line">剩余 <text class="number">{{days}}</text> 天</view>
    <view v-else class="balance-line">{{card.productSnapshot?.validDays?card.productSnapshot.validDays+' 天':card.cardType==='MONTH_CARD'?'月卡':'次卡'}}</view>
    <view class="spread foot">
      <text v-if="expiry">{{expiry}} 到期</text>
      <text v-else-if="card.status==='PENDING_PAYMENT'">付款后生效</text>
      <button v-if="active&&stores" @tap.stop="$emit('book')">去预约</button>
      <text v-else-if="active">暂无可约门店</text>
    </view>
  </view>
</template>
<style scoped>
.pass{position:relative;overflow:hidden;box-sizing:border-box;min-height:182px;background:#29292e;color:#eee;border-radius:18px;padding:14px 16px;font-size:12px;margin-bottom:12px}
.live{background:linear-gradient(115deg,#ffbd91,#fa8456);color:#2c1912}
.orbit{position:absolute;right:-52px;top:-23px;width:160px;height:160px;border:25px solid #24140716;border-right-color:transparent;border-radius:50%;transform:rotate(-28deg);box-shadow:0 0 0 1px #ffffff30}
.spread{position:relative;display:flex;justify-content:space-between;align-items:center;gap:5px;line-height:18px}
.issuer,.product{overflow:hidden;white-space:nowrap;text-overflow:ellipsis}
.issuer{font-weight:700;letter-spacing:2px;max-width:68%}
.product{position:relative;font-size:18px;line-height:26px;font-weight:600;margin-top:12px}
.detail .product{white-space:normal;overflow-wrap:anywhere}
.balance-line{position:relative;height:47px;line-height:47px}
.number{font-size:36px;line-height:1.1;font-weight:650;letter-spacing:-1px}
.foot{margin-top:11px;min-height:39px}
.foot button{background:#201916;color:white;margin:0;width:auto;min-height:39px;line-height:39px;border-radius:20px;font-size:13px;padding:0 18px;flex-shrink:0}
.pass:active{opacity:.88}
</style>
