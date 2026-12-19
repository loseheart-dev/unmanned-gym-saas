<script setup>
defineProps({kind:{type:String,required:true},title:String})
</script>

<template>
  <view class="gate-stage" :class="kind" aria-live="polite">
    <view class="symbol" aria-hidden="true">
      <view v-if="kind==='scan'" class="finder">
        <view class="corner nw"/><view class="corner ne"/>
        <view class="corner sw"/><view class="corner se"/>
        <view class="sweep"/>
      </view>
      <template v-else-if="kind==='failure'||kind==='verify'">
        <view class="exception"><view class="stroke"/><view class="dot"/></view>
      </template>
      <template v-else>
        <view class="halo"/>
        <view class="gate-lock" :class="{'door-success':kind==='success'}">
          <view class="shackle"/><view class="keyhole"/>
        </view>
      </template>
    </view>
    <view class="stage-title" :class="{long:title&&title.length>10}">{{title}}</view>
  </view>
</template>

<style scoped>
.gate-stage{display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;--size:196px;color:#aaaab2}
.symbol,.exception{position:relative;display:flex;justify-content:center;align-items:center}
.symbol{width:var(--size);height:var(--size)}
.stage-title{font-size:23px;line-height:1.45;font-weight:600;min-height:34px;margin:20px 0 0;padding:0 8px;overflow-wrap:anywhere;color:#f3f3f4}
.long{font-size:17px;font-weight:500;max-width:15em;text-wrap:balance}
.finder{position:relative;width:90%;height:90%;color:#f3f3f4}
.corner{box-sizing:border-box;position:absolute;width:22%;height:22%;border:4px solid currentColor}
.nw{left:0;top:0;border-width:4px 0 0 4px;border-radius:19px 0 0 0}
.ne{right:0;top:0;border-width:4px 4px 0 0;border-radius:0 19px 0 0}
.sw{left:0;bottom:0;border-width:0 0 4px 4px;border-radius:0 0 0 19px}
.se{right:0;bottom:0;border-width:0 4px 4px 0;border-radius:0 0 19px 0}
.sweep{position:absolute;left:7%;width:86%;top:50%;height:2px;border-radius:2px;background:#ff865a;box-shadow:0 0 12px #ff865a60;animation:scan 2.5s ease-in-out infinite}
@keyframes scan{0%,100%{transform:translateY(calc(var(--size) * -.34));opacity:.35}50%{transform:translateY(calc(var(--size) * .34));opacity:1}}
.success{color:#65d8ab}
.opening,.failure,.verify{color:#ff865a}
.failure .stage-title,.verify .stage-title{color:#ff9a71}
.exception{box-sizing:border-box;width:84px;height:84px;border:5px solid currentColor;border-radius:50%;flex-direction:column;gap:8px}
.stroke,.dot,.keyhole{background:currentColor;border-radius:8px;width:7px}
.stroke{height:30px}
.dot{height:7px}
.halo{position:absolute;width:76%;height:76%;border-radius:50%;background:currentColor;opacity:.09}
.halo:before{content:"";position:absolute;inset:-14%;border:2px solid currentColor;border-radius:50%}
.gate-lock{position:relative;box-sizing:border-box;display:flex;justify-content:center;align-items:center;width:68px;height:50px;border:5px solid currentColor;border-radius:12px;margin-top:31px}
.keyhole{height:14px}
.shackle{position:absolute;box-sizing:border-box;bottom:100%;left:7px;width:44px;height:37px;border:5px solid currentColor;border-radius:24px 24px 0 0;border-bottom:0;transform-origin:3px 100%}
.opening .halo{animation:pulse 1.8s ease-in-out infinite}
.opening .gate-lock{animation:turn 1.8s ease-in-out infinite}
.door-success .shackle{transform:translateY(-5px) rotate(-30deg);animation:unlock .52s ease-out}
@keyframes pulse{0%,100%{transform:scale(.9);opacity:.06}50%{transform:scale(1.06);opacity:.15}}
@keyframes turn{0%,55%,100%{transform:none}20%{transform:rotate(-6deg)}38%{transform:rotate(5deg)}}
@keyframes unlock{from{transform:none}40%{transform:translateY(-7px)}to{transform:translateY(-5px) rotate(-30deg)}}
@media(max-height:730px){.gate-stage{--size:172px}}
@media(max-height:620px){.gate-stage{--size:152px}.stage-title{margin-top:13px}}
@media(prefers-reduced-motion:reduce){.sweep,.opening .halo,.opening .gate-lock,.door-success .shackle{animation:none}}
</style>
