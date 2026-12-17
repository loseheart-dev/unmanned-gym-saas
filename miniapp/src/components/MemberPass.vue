<script setup>
import {computed} from 'vue'
import {dateKey,hm} from '../time.mjs'
import {cardState} from '../member.mjs'
const props=defineProps({card:Object,now:Number,merchant:String,stores:Number,status:String,detail:Boolean})
defineEmits(['open','book'])
const total=computed(()=>props.card.totalCount||props.card.productSnapshot?.totalCount)
const active=computed(()=>cardState(props.card,props.now)==='ACTIVE')
const days=computed(()=>Math.ceil((Date.parse(props.card.validTo)-props.now)/86400000))
</script>
<template>
  <view class="pass" :class="{live:active}">
    <view class="orbit"/>
    <view class="face" :role="detail?'text':'button'" @tap="!detail && $emit('open')">
      <view class="spread">
        <text class="issuer">{{merchant||'MONO'}}</text>
        <text>{{active&&days<=7?'即将到期':status}}{{detail?'':'  ›'}}</text>
      </view>
      <view class="product">{{card.productSnapshot?.name||card.productName||'会员卡'}}</view>
      <view v-if="card.cardType!=='MONTH_CARD' && card.remainingCount!=null"><text class="number">{{card.remainingCount}}</text> 次{{total?' / 共 '+total+' 次':''}}</view>
      <view v-else-if="active&&days>0"><text class="number">{{days}}</text> 天剩余</view>
      <view v-else>{{card.productSnapshot?.validDays?card.productSnapshot.validDays+' 天':'月卡'}}</view>
      <view v-if="total && card.cardType!=='MONTH_CARD' && card.remainingCount!=null" class="track"><view :style="{width:Math.min(100,100*card.remainingCount/total)+'%'}"/></view>
      <view v-if="card.validTo">{{dateKey(card.validTo)}} {{hm(card.validTo)}} 到期</view>
      <view v-else-if="card.status==='PENDING_PAYMENT'">付款后生效</view>
    </view>
    <view v-if="active" class="spread foot">
      <text>{{stores?'适用门店 · '+stores+' 家':'暂无可约门店'}}</text>
      <button v-if="stores" @tap="$emit('book')">去预约</button>
    </view>
  </view>
</template>
<style scoped>
.pass{position:relative;overflow:hidden;background:#29292e;color:#eee;border-radius:30rpx;padding:30rpx 34rpx;margin:24rpx 0;font-size:25rpx}
.live{background:linear-gradient(115deg,#ffab78,#ff7849 78%);color:#27150e}
.orbit{position:absolute;right:-105rpx;top:-46rpx;width:320rpx;height:320rpx;border:50rpx solid #24140716;border-right-color:transparent;border-radius:50%;transform:rotate(-28deg);box-shadow:0 0 0 2rpx #ffffff30}
.face,.foot{position:relative}
.spread{display:flex;justify-content:space-between;align-items:center;gap:12rpx}
.issuer{font-weight:700;letter-spacing:4rpx;max-width:68%;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}
.product{font-size:36rpx;font-weight:600;margin:30rpx 0 6rpx;overflow-wrap:anywhere}
.number{font-size:80rpx;line-height:1.15;font-weight:650;letter-spacing:-3rpx}
.track{border-radius:6rpx;background:#80808044;margin:20rpx 0;height:8rpx;overflow:hidden}
.track view{background:currentColor;height:100%}
.foot{border-top:1px solid #24140730;margin-top:24rpx;padding-top:18rpx}
.foot button{background:#201916;color:white;margin:0;width:auto;min-height:76rpx;line-height:76rpx;border-radius:40rpx;font-size:27rpx;padding:0 36rpx}
</style>
