<script setup>
import {ref,onMounted,onUnmounted} from 'vue'
import {back} from '../navigation.mjs'
import MonoIcon from './MonoIcon.vue'
defineProps({title:String,home:Boolean})
defineEmits(['home'])
const metrics=ref({})
// #ifdef MP-WEIXIN
function measure(){
  const {statusBarHeight=0,windowWidth}=wx.getWindowInfo()
  const menu=wx.getMenuButtonBoundingClientRect()
  const valid=menu?.height>0&&menu.top>=statusBarHeight
  const bar=valid?menu.height+2*(menu.top-statusBarHeight):44
  const side=valid?windowWidth-menu.left+6:96
  metrics.value={'--status':statusBarHeight+'px','--bar':bar+'px','--side':side+'px'}
}
measure()
onMounted(()=>wx.onWindowResize(measure))
onUnmounted(()=>wx.offWindowResize(measure))
// #endif
</script>
<template>
  <view class="header-space" :style="metrics">
    <view class="header-surface">
      <view class="header-row">
        <template v-if="title">
          <view class="back" role="button" @tap="back()" aria-label="返回"><MonoIcon name="ChevronLeft" :size="24"/></view>
          <view v-if="home" class="home-link" role="button" @tap="$emit('home')">首页</view>
          <view class="screen-title">{{title}}</view>
        </template>
        <view v-else class="brand"><view class="brand-mark"/>MONO</view>
      </view>
    </view>
  </view>
</template>
<style scoped>
.header-space{--status:env(safe-area-inset-top,0px);--bar:52px;--side:88px;height:calc(var(--status) + var(--bar))}
.header-surface{position:fixed;left:0;right:0;top:0;z-index:8;background:#101012;padding-top:var(--status)}
.header-row{position:relative;display:flex;align-items:center;max-width:560px;box-sizing:border-box;margin:auto;padding:0 var(--gutter,20px);height:var(--bar)}
.brand{display:flex;align-items:center;font-size:18px;font-weight:680;letter-spacing:1px;gap:7px}
.brand-mark{box-sizing:border-box;width:21px;height:21px;border-radius:50%;border:2px solid #ff865a;border-right-color:transparent;transform:rotate(-30deg)}
.back,.home-link{height:44px;width:40px;display:flex;align-items:center}
.home-link{font-size:12px;color:#aaaab2}
.screen-title{position:absolute;left:var(--side);right:var(--side);text-align:center;font-size:16px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
</style>
