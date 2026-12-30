<script setup>
import {computed,nextTick,ref,watch} from 'vue'
import MonoIcon from './MonoIcon.vue'
import {bookingTime,canPay,overtimeRule,departureRule,accessRule} from '../bookingConfirm.mjs'
import {range} from '../experience.mjs'

const props=defineProps({
  store:Object,bookingSlot:Object,order:Object,details:Object,cover:String,now:Number,
  options:Array,channel:[String,Number],busy:Boolean,failed:Boolean,extending:Boolean
})
const emit=defineEmits(['edit','select','submit','reservation'])
const time=computed(()=>bookingTime(props.bookingSlot,props.now))
const chosen=computed(()=>props.options.find(o=>o.id===props.channel))
const allowed=computed(()=>canPay(props.bookingSlot,props.order,props.now))
const disabled=computed(()=>props.busy||props.failed||!allowed.value||!chosen.value||chosen.value.disabled)
const action=computed(()=>props.extending?'确认续时':props.order.id?'继续支付':'确认预约')
const shortName=computed(()=>props.store.name?.replace(/^MONO\s*·\s*/i,''))
const rule=computed(()=>props.order.ruleSnapshot||props.details||{})
const earlyExit=computed(()=>departureRule(rule.value,chosen.value?.cardType||props.order.benefitType))
const broken=ref(false)
watch(()=>props.cover,()=>{broken.value=false})

const popup=ref(),panel=ref(''),sequence=ref(0)
const opened=ref(false)
function open(name){
  if(props.busy||opened.value||(name==='pay'&&disabled.value))return
  panel.value=name
  // uni-popup 关闭时保留旧实例 300ms，快速重开时不能复用它。
  opened.value=true
  sequence.value++
  nextTick(()=>{if(opened.value)popup.value?.open()})
}
function close(){
  opened.value=false
  popup.value.close()
}
function submit(){
  if(!opened.value||panel.value!=='pay'||disabled.value)return
  close()
  emit('submit')
}
// 下拉刷新会替换价格和可用权益，不能沿用刷新前的确认。
watch(()=>props.busy,value=>{if(value&&opened.value)close()})
</script>

<template>
  <view class="booking-confirm">
    <view class="booking-cover">
      <image v-if="cover&&!broken" class="photo" mode="aspectFill" :src="cover" aria-hidden="true" @error="broken=true"/>
      <view class="shade"/>
      <view class="booking-place"><MonoIcon name="MapPin" tone="accent" :size="18"/>{{store.name}}</view>
      <view class="booking-date"><text v-if="time.relative">{{time.relative}}　</text>{{time.date}} · {{time.weekday}}</view>
      <view class="booking-time" :class="{overnight:time.overnight}">
        <text>{{time.start}}</text><view class="dash"/><text v-if="time.overnight" class="tomorrow">次日</text><text>{{time.end}}</text>
      </view>
      <view class="booking-meta">
        <text>{{time.minutes}} 分钟 · {{time.count}} 个时段</text>
        <view v-if="!order.id&&!extending" class="booking-edit" role="button" @tap="!busy&&$emit('edit')">修改时段<MonoIcon name="ChevronRight" tone="accent" :size="14"/></view>
        <text v-else-if="order.status==='PENDING_PAYMENT'">{{allowed?'待支付':'已过支付时间'}}</text>
      </view>
    </view>
    <view class="booking-heading">支付方式</view>
    <view role="radiogroup" aria-label="支付方式">
      <view v-for="item in options" :key="item.id" role="radio" :aria-checked="channel===item.id"
        :aria-disabled="!!item.disabled||busy" :aria-label="item.title+'，'+item.detail"
        class="payment-choice" :class="{selected:channel===item.id,unavailable:item.disabled}"
        @tap="!busy&&!item.disabled&&$emit('select',item.id)">
        <view v-if="item.id==='MOCK'" class="mock-icon" aria-hidden="true"><view/></view>
        <MonoIcon v-else :name="item.icon" :tone="channel===item.id?'accent':'item'" :size="23"/>
        <view class="payment-name">{{item.title}}<view class="payment-detail">{{item.detail}}</view></view>
        <view class="payment-check"/>
      </view>
    </view>
    <view class="booking-links">
      <view class="booking-rules" role="button" @tap="open('rules')">退改与超时规则<MonoIcon name="ChevronRight" :size="14"/></view>
      <view v-if="order.id" class="booking-rules" role="button" @tap="!busy&&$emit('reservation')">预约详情<MonoIcon name="ChevronRight" :size="14"/></view>
    </view>
    <view class="booking-dock">
      <view aria-live="polite">
        <view class="payment-detail">{{chosen?.label||'支付方式'}}</view>
        <view class="booking-total">{{chosen?.total||'请选择'}}</view>
      </view>
      <button class="booking-primary" :disabled="disabled" @tap="open('pay')">{{!allowed?(order.id?'订单已变更':'时段不可约'):chosen?.cardType&&!extending&&!order.id?'用卡预约':action}}</button>
    </view>
    <uni-popup :key="sequence" ref="popup" type="bottom" mask-background-color="rgba(0,0,0,.67)" :safe-area="false" @change="opened=$event.show">
      <view class="booking-sheet" role="dialog" :aria-label="panel==='rules'?'退改与超时规则':action" @touchmove.stop.prevent>
        <template v-if="panel==='rules'">
          <view class="booking-heading">退改与超时规则</view>
          <view>预约开始前且未入场，取消后全额退款或返还会员卡权益。</view>
          <view class="booking-overtime">{{accessRule(rule)}}</view>
          <view class="booking-overtime">{{earlyExit}}</view>
          <view class="booking-overtime">{{overtimeRule(rule)}}</view>
        </template>
        <template v-else-if="panel==='pay'">
          <view class="booking-heading">{{action}}</view>
          <view>{{shortName}} · {{time.date}}　{{range(bookingSlot.startAt,bookingSlot.endAt)}}</view>
          <view>{{chosen?.summary}}</view>
          <view class="booking-overtime">{{earlyExit}}</view>
          <button class="booking-primary" :disabled="disabled" @tap="submit">{{action}}</button>
        </template>
        <button class="booking-close" @tap="close">{{panel==='rules'?'关闭':'取消'}}</button>
      </view>
    </uni-popup>
  </view>
</template>

<style scoped>
.booking-confirm{padding:18px 0 24px;color:#f6f6f7}
.booking-cover{position:relative;overflow:hidden;border-radius:19px;padding:19px;background:#37373d}
.photo,.shade{position:absolute;left:0;top:0;width:100%;height:100%}
.shade{background:linear-gradient(90deg,#101012d9,#10101266),linear-gradient(0deg,#151518,#10101230 95%);box-shadow:inset 0 0 0 1px #ffffff16;border-radius:19px}
.booking-place,.booking-date,.booking-time,.booking-meta{position:relative}
.booking-place,.booking-meta,.booking-time,.booking-edit,.payment-choice,.booking-links,.booking-rules,.booking-dock{display:flex;align-items:center}
.booking-place,.booking-heading{font-weight:600;font-size:17px;line-height:23px;gap:7px}
.booking-date{margin:36px 0 4px;line-height:20px}
.booking-time{font-size:clamp(29px,9vw,39px);line-height:1.2;letter-spacing:-1.4px;font-weight:630;gap:12px;white-space:nowrap}
.dash{width:26px;height:2px;background:#ff865a}
.tomorrow{font-size:13px;letter-spacing:0;margin-right:-6px}
.booking-meta,.booking-links,.booking-dock{justify-content:space-between;gap:8px}
.booking-meta{margin-top:13px;color:#dfdfe3;font-size:13px;min-height:31px}
.booking-edit,.booking-rules{min-height:44px;white-space:nowrap}
.booking-edit{color:#ff9975;margin:-7px -3px -6px 0}
.booking-heading{margin:27px 0 14px;color:#f6f6f7}
.payment-choice{padding:13px 14px;min-height:73px;box-sizing:border-box;gap:13px;border-radius:14px;margin-bottom:8px;background:#1d1d21;border:1px solid transparent}
.payment-choice.selected{background:#2a201e;border-color:#ff865a}
.payment-choice.unavailable{opacity:.55}
.payment-choice:active,.booking-edit:active,.booking-rules:active{opacity:.7}
.mock-icon{width:23px;display:flex;justify-content:center;flex-shrink:0}
.mock-icon>view{border:1.6px solid currentColor;border-radius:3px;width:13px;height:16px}
.mock-icon>view:after{content:"";display:block;width:3px;height:6px;border:solid currentColor;border-width:0 1.6px 1.6px 0;transform:rotate(43deg);margin:3px auto}
.selected .mock-icon{color:#ff936c}
.payment-name{flex:1;min-width:0;font-size:15px;line-height:21px;font-weight:550;overflow-wrap:anywhere}
.payment-detail{color:#aaaab2;font-size:13px;line-height:18px;font-weight:400}
.payment-name .payment-detail{margin-top:4px}
.payment-check{width:19px;height:19px;box-sizing:border-box;border:1px solid #74747f;border-radius:50%;flex-shrink:0}
.selected .payment-check{background:#ff865a;border-color:#ff865a}
.selected .payment-check:after{content:"";display:block;width:5px;height:9px;border:solid #141415;border-width:0 2px 2px 0;transform:rotate(43deg);margin:2px 0 0 5px}
.booking-links{margin-top:12px}
.booking-rules{color:#ddd;font-size:13px;gap:9px}
.booking-dock{position:fixed;z-index:5;left:0;right:0;bottom:0;box-sizing:border-box;margin:auto;max-width:560px;padding:14px var(--gutter,20px) max(24px,env(safe-area-inset-bottom));background:#141416;border-top:1px solid #303034}
.booking-total{margin-top:3px;font-size:21px;line-height:26px;font-weight:650}
.booking-primary,.booking-close{box-sizing:border-box;font-family:inherit;margin:0;border-radius:14px;text-align:center;padding:0}
.booking-primary{color:#1a1210;background:#ff865a;font-size:16px;line-height:50px;min-height:50px;font-weight:650;width:54%}
.booking-primary[disabled]{color:#a3a3aa;background:#28282c}
.booking-primary:after,.booking-close:after{border:none}
.booking-sheet{box-sizing:border-box;margin:0 auto max(12px,env(safe-area-inset-bottom));width:92%;max-width:420px;max-height:84vh;overflow:auto;background:#212125;border-radius:22px;padding:24px 24px 12px;font-size:14px;color:#ccc;line-height:1.9;overflow-wrap:anywhere}
.booking-sheet .booking-heading{margin:0 0 12px}
.booking-sheet .booking-primary{width:100%;margin-top:24px}
.booking-overtime{margin-top:10px}
.booking-close{margin-top:4px;line-height:44px;min-height:44px;background:transparent;color:white;font-size:14px;width:100%}
@media(max-width:355px){
  .booking-cover{padding:16px}
  .booking-time{gap:8px}
  .overnight{font-size:26px}
  .overnight .dash{width:15px}
  .booking-dock .payment-detail{font-size:12px}
  .booking-total{font-size:19px}
  .booking-sheet{padding:20px 16px 10px}
}
</style>
