<script setup>
import {computed, getCurrentInstance, onBeforeUnmount, ref} from 'vue'
import {cropRect, shiftCrop, profileChanges} from '../profile.mjs'
import {request, token} from '../api'

const props = defineProps({profile:Object, onboarding:Boolean})
const emit = defineEmits(['close', 'saved', 'expired'])
const owner = getCurrentInstance().proxy
const name = ref(props.profile.nickname || ''), avatar = ref(props.profile.avatarData || '')
const busy = ref(false), error = ref(''), photo = ref(null), rect = ref(null), zoom = ref(1)
const initial = computed(() => Array.from(name.value.trim() || 'M')[0])
const frame = Math.min(uni.upx2px(460), 280)
const imageStyle = computed(() => {
  const {x, y, size} = rect.value
  const scale = frame / size
  return {width:photo.value.width*scale+'px', height:photo.value.height*scale+'px',
    left:-x*scale+'px', top:-y*scale+'px'}
})
let drag, disposed = false
function clearCrop() {
  // #ifdef H5
  if (photo.value?.path.startsWith('blob:')) URL.revokeObjectURL(photo.value.path)
  // #endif
  photo.value = null
  drag = null
  error.value = ''
}
onBeforeUnmount(() => { disposed = true; clearCrop() })
function stopDrag() { drag = null }
function startDrag(e) {
  if (busy.value) return
  const point = e.touches?.[0] || e
  drag = {x:point.clientX, y:point.clientY, rect:rect.value}
}
function move(e) {
  if (!drag || busy.value) return
  const point = e.touches?.[0] || e, scale = drag.rect.size / frame
  rect.value = shiftCrop(photo.value, drag.rect, zoom.value,
    (point.clientX-drag.x)*scale, (point.clientY-drag.y)*scale)
}
function resize(e) {
  zoom.value = e.detail.value / 100
  rect.value = shiftCrop(photo.value, rect.value, zoom.value)
}
async function pick(source, path) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (!path) {
      const result = await uni.chooseImage({count:1, sourceType:[source], sizeType:['compressed']})
      path = result.tempFilePaths[0]
    }
    if (!path) return
    const {width, height} = await uni.getImageInfo({src:path})
    if (!width || !height || width * height > 32000000) throw Error()
    if (disposed) return
    zoom.value = 1
    photo.value = {path, width, height}
    rect.value = cropRect(photo.value)
  } catch (e) {
    if (!/cancel/i.test(e.errMsg || e.message)) error.value = '照片读取失败，请检查权限或换一张照片'
    // #ifdef H5
    if (path?.startsWith('blob:')) URL.revokeObjectURL(path)
    // #endif
  } finally { busy.value = false }
}
function wechatAvatar(e) {
  if (e.detail.avatarUrl) pick('wechat', e.detail.avatarUrl)
  else if (!/cancel/i.test(e.detail.errMsg || '')) error.value = '微信头像不可用，请重新选择'
}

async function renderAvatar() {
  let canvas, image
  // #ifdef MP-WEIXIN
  canvas = await new Promise(resolve => uni.createSelectorQuery().in(owner)
    .select('#avatarCanvas').fields({node:true}).exec(result => resolve(result[0]?.node)))
  image = canvas.createImage()
  // #endif
  // #ifdef H5
  canvas = document.createElement('canvas')
  image = new Image()
  // #endif
  const edge = 320
  canvas.width = canvas.height = edge
  await new Promise((resolve, reject) => {
    image.onload = resolve
    image.onerror = reject
    image.src = photo.value.path
  })
  const context = canvas.getContext('2d')
  context.fillStyle = '#ffffff'
  context.fillRect(0, 0, edge, edge)
  const {x, y, size} = rect.value
  context.drawImage(image, x, y, size, size, 0, 0, edge, edge)
  const data = canvas.toDataURL('image/jpeg', 0.85)
  if (!data.startsWith('data:image/jpeg;base64,') || data.length > 349551) throw Error()
  return data
}
async function usePhoto() {
  if (busy.value) return
  busy.value = true
  let timeout
  try {
    avatar.value = await Promise.race([renderAvatar(),
      new Promise((_, reject) => { timeout = setTimeout(reject, 10000) })])
    clearCrop()
  } catch { error.value = '裁切失败，请重试或返回重新选图' }
  finally { clearTimeout(timeout); busy.value = false }
}
async function submit(skip, value) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const data = skip ? {skipProfile:true} : profileChanges(props.profile, value ?? name.value, avatar.value)
    const saved = await request('/me', data, 'POST')
    emit('saved', saved, skip)
  } catch (e) {
    if (!token()) emit('expired')
    else error.value = e.message || '保存失败，请重试'
  } finally { busy.value = false }
}
function dismiss() {
  if (busy.value) return
  if (props.onboarding) submit(true)
  else emit('close')
}
function updateName(e) { name.value = e.detail.value }
</script>

<template>
  <view class="shade" role="dialog" :aria-label="onboarding?'完善资料':'编辑资料'">
    <view class="scrim" @touchmove.stop.prevent @tap="!onboarding&&!busy&&!photo&&dismiss()"/>
    <view class="editor">
      <template v-if="photo">
        <view class="heading">裁切头像</view>
        <view class="frame" :style="{width:frame+'px',height:frame+'px'}"
          @touchstart="startDrag" @touchmove.stop.prevent="move" @touchend="stopDrag" @touchcancel="stopDrag"
          @mousedown.prevent="startDrag" @mousemove="move" @mouseup="stopDrag" @mouseleave="stopDrag">
          <image :src="photo.path" :style="imageStyle" mode="scaleToFill" :draggable="false"/>
          <view class="mask"/>
        </view>
        <slider aria-label="缩放头像" :min="100" :max="300" :value="zoom*100" :disabled="busy" :block-size="20"
          activeColor="#ff794e" backgroundColor="#45454b" @changing="resize" @change="resize"/>
        <view v-if="error" class="problem">{{error}}</view>
        <view class="actions">
          <button :disabled="busy" @tap="clearCrop">取消</button>
          <button class="primary" :disabled="busy" :loading="busy" @tap="usePhoto">使用照片</button>
        </view>
        <!-- #ifdef MP-WEIXIN -->
        <canvas id="avatarCanvas" type="2d" class="export"/>
        <!-- #endif -->
      </template>
      <form v-else @submit="submit(false,$event.detail.value.nickname)">
        <view class="heading">{{onboarding?'完善资料':'编辑资料'}}</view>
        <view class="portrait">
          <image v-if="avatar" :src="avatar" mode="aspectFill"/>
          <text v-else>{{initial}}</text>
        </view>
        <view class="sources">
          <!-- #ifdef MP-WEIXIN -->
          <button open-type="chooseAvatar" :disabled="busy" @chooseavatar="wechatAvatar">微信头像</button>
          <!-- #endif -->
          <button :disabled="busy" @tap="pick('album')">从相册选</button>
          <button :disabled="busy" @tap="pick('camera')">拍照</button>
        </view>
        <label class="field">
          <text>昵称</text>
          <!-- #ifdef MP-WEIXIN -->
          <input name="nickname" type="nickname" :value="name" @input="updateName" @blur="updateName"
            maxlength="64" placeholder="使用微信昵称或输入昵称" :cursor-spacing="96"/>
          <!-- #endif -->
          <!-- #ifdef H5 -->
          <input name="nickname" v-model="name" maxlength="64" placeholder="输入昵称"/>
          <!-- #endif -->
        </label>
        <view v-if="error" class="problem">{{error}}</view>
        <view class="actions">
          <button :disabled="busy" @tap="dismiss">{{onboarding?'跳过':'取消'}}</button>
          <button class="primary" form-type="submit" :disabled="busy" :loading="busy">保存</button>
        </view>
      </form>
    </view>
  </view>
</template>

<style scoped>
.shade,.scrim{position:fixed;inset:0;z-index:100}
.scrim{background:rgba(0,0,0,.68)}
.editor{position:absolute;bottom:0;left:0;right:0;z-index:101;box-sizing:border-box;max-height:94vh;overflow:auto;margin:auto;max-width:560px;padding:42rpx 36rpx calc(38rpx + env(safe-area-inset-bottom));background:#1b1b1f;color:#fafafa;border-radius:36rpx 36rpx 0 0;border-top:1px solid #36363a}
.heading{font-size:38rpx;font-weight:600}
.portrait,.frame{margin:30rpx auto;overflow:hidden;position:relative}
.portrait{width:156rpx;height:156rpx;display:flex;align-items:center;justify-content:center;border-radius:50%;background:#31221c;font-size:60rpx;color:#ff794e}
.portrait image,.mask{width:100%;height:100%}
.frame{touch-action:none;cursor:move;user-select:none;background:#fff}
.frame image,.mask{position:absolute;pointer-events:none}
.mask{inset:0;border-radius:50%;box-shadow:0 0 0 500px rgba(0,0,0,.54)}
.export{position:fixed;left:-500px;top:0;width:320px;height:320px;pointer-events:none}
.actions,.sources,.field{display:flex;align-items:center;gap:18rpx}
.actions{margin-top:38rpx}
.editor button{flex:1;padding:0;margin:0;background:#2c2c31;color:#fafafa;border:0;border-radius:20rpx;font-size:30rpx;font-weight:550;line-height:92rpx;min-height:92rpx}
.editor button::after{border:none}
.editor .primary{background:#ff794e;color:#201009}
.editor button[disabled]{opacity:.6}
.sources button{font-size:26rpx;line-height:76rpx;min-height:76rpx}
.field{margin-top:32rpx;padding:18rpx 0;border-bottom:1px solid #38383b;font-size:29rpx}
.field input{flex:1;min-width:0;text-align:right;background:transparent;color:#fafafa;font-size:29rpx;min-height:66rpx;line-height:normal;margin:0;padding:0;font-weight:400}
.problem{margin-top:22rpx;font-size:26rpx;color:#ff906f}
</style>
