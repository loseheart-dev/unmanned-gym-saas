<script setup>
import {computed, getCurrentInstance, onBeforeUnmount, ref} from 'vue'
import {cropRect, shiftCrop, profileChanges} from '../profile.mjs'
import {request, token} from '../api'

const props = defineProps({profile:Object, onboarding:Boolean})
const emit = defineEmits(['close', 'saved', 'expired'])
// #ifdef MP-WEIXIN
const owner = getCurrentInstance().proxy
// #endif
const name = ref(props.profile.nickname || ''), avatar = ref(props.profile.avatarData || '')
const busy = ref(false), error = ref(''), photo = ref(null)
const initial = computed(() => Array.from(name.value.trim() || 'M')[0])
// #ifdef H5
const rect = ref(null), zoom = ref(1)
const frame = Math.min(uni.upx2px(460), 280)
const imageStyle = computed(() => {
  const {x, y, size} = rect.value
  const scale = frame / size
  return {width:photo.value.width*scale+'px', height:photo.value.height*scale+'px',
    left:-x*scale+'px', top:-y*scale+'px'}
})
let drag, disposed = false
function clearCrop() {
  if (photo.value?.path.startsWith('blob:')) URL.revokeObjectURL(photo.value.path)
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
async function pick() {
  if (busy.value) return
  let path
  error.value = ''
  try {
    const result = await uni.chooseImage({count:1, sourceType:['album'], sizeType:['compressed']})
    path = result.tempFilePaths[0]
    if (!path || disposed) return
    busy.value = true
    const {width, height} = await uni.getImageInfo({src:path})
    if (!width || !height || width * height > 32000000) throw Error()
    if (disposed) return
    zoom.value = 1
    photo.value = {path, width, height}
    rect.value = cropRect(photo.value)
  } catch (e) {
    if (!/cancel/i.test(e.errMsg || e.message)) error.value = '照片读取失败，请检查权限或换一张照片'
  } finally {
    if (!photo.value && path?.startsWith('blob:')) URL.revokeObjectURL(path)
    busy.value = false
  }
}
// #endif
// #ifdef MP-WEIXIN
function wechatAvatar({detail}) {
  // 微信已完成裁切，直接压缩到草稿，保存时再上传。
  if (detail.avatarUrl) usePhoto(detail.avatarUrl)
  else if (detail.errMsg && !/cancel/i.test(detail.errMsg)) error.value = '头像读取失败，请重新选择'
}
// #endif

async function renderAvatar(path, region) {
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
    image.src = path
  })
  if (!image.width || !image.height || image.width * image.height > 32000000) throw Error()
  const context = canvas.getContext('2d')
  context.fillStyle = '#ffffff'
  context.fillRect(0, 0, edge, edge)
  const {x, y, size} = region || cropRect(image)
  context.drawImage(image, x, y, size, size, 0, 0, edge, edge)
  const data = canvas.toDataURL('image/jpeg', 0.85)
  if (!data.startsWith('data:image/jpeg;base64,') || data.length > 349551) throw Error()
  return data
}
async function usePhoto(path, region) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  let timeout
  try {
    avatar.value = await Promise.race([renderAvatar(path, region),
      new Promise((_, reject) => { timeout = setTimeout(reject, 10000) })])
    // #ifdef H5
    clearCrop()
    // #endif
  } catch { error.value = '头像处理失败，请重试或换一张照片' }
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
      <!-- #ifdef H5 -->
      <template v-if="photo">
        <view class="heading">裁切头像</view>
        <view class="frame" :style="{width:frame+'px',height:frame+'px'}"
          @touchstart="startDrag" @touchmove.stop.prevent="move" @touchend="stopDrag" @touchcancel="stopDrag"
          @mousedown.prevent="startDrag" @mousemove="move" @mouseup="stopDrag" @mouseleave="stopDrag">
          <image class="crop-image" :src="photo.path" :style="imageStyle" mode="scaleToFill" :draggable="false"/>
          <view class="mask"/>
        </view>
        <slider aria-label="缩放头像" :min="100" :max="300" :value="zoom*100" :disabled="busy" :block-size="20"
          activeColor="#ff794e" backgroundColor="#45454b" @changing="resize" @change="resize"/>
        <view v-if="error" class="problem">{{error}}</view>
        <view class="actions">
          <button class="action" :disabled="busy" @tap="clearCrop">取消</button>
          <button class="action primary" :disabled="busy" :loading="busy" @tap="usePhoto(photo.path, rect)">使用照片</button>
        </view>
      </template>
      <!-- #endif -->
      <!-- #ifdef MP-WEIXIN -->
      <canvas id="avatarCanvas" type="2d" class="export"/>
      <!-- #endif -->
      <form v-if="!photo" @submit="submit(false,$event.detail.value.nickname)">
        <view class="heading">{{onboarding?'完善资料':'编辑资料'}}</view>
        <view class="portrait">
          <image v-if="avatar" class="avatar" :src="avatar" mode="aspectFill"/>
          <text v-else>{{initial}}</text>
          <view class="camera" aria-hidden="true"><uni-icons type="camera-filled" :size="16" color="#201009"/></view>
          <!-- #ifdef MP-WEIXIN -->
          <button class="avatar-button" aria-label="更换头像" open-type="chooseAvatar" :disabled="busy" @chooseavatar="wechatAvatar"/>
          <!-- #endif -->
          <!-- #ifdef H5 -->
          <button class="avatar-button" aria-label="更换头像" :disabled="busy" @tap="pick"/>
          <!-- #endif -->
        </view>
        <label class="field">
          <text>昵称</text>
          <!-- #ifdef MP-WEIXIN -->
          <input class="nickname" name="nickname" aria-label="昵称" type="nickname" :value="name" @input="updateName" @blur="updateName"
            maxlength="64" placeholder="输入昵称" :cursor-spacing="96"/>
          <!-- #endif -->
          <!-- #ifdef H5 -->
          <input class="nickname" name="nickname" aria-label="昵称" v-model="name" maxlength="64" placeholder="输入昵称"/>
          <!-- #endif -->
        </label>
        <view v-if="error" class="problem">{{error}}</view>
        <view class="actions">
          <button class="action" :disabled="busy" @tap="dismiss">{{onboarding?'跳过':'取消'}}</button>
          <button class="action primary" form-type="submit" :disabled="busy" :loading="busy">保存</button>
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
.portrait,.frame{margin:30rpx auto;position:relative}
.portrait{width:156rpx;height:156rpx;display:flex;align-items:center;justify-content:center;border-radius:50%;background:#31221c;font-size:60rpx;color:#ff794e}
.avatar,.mask{width:100%;height:100%}
.avatar{border-radius:50%}
.camera{position:absolute;right:0;bottom:0;display:flex;align-items:center;justify-content:center;width:46rpx;height:46rpx;border-radius:50%;background:#ff794e;border:4rpx solid #1b1b1f;line-height:1}
.avatar-button{position:absolute;inset:0;width:100%;height:100%;min-height:0;margin:0;padding:0;background:transparent;border-radius:0}
.avatar-button::after,.action::after{border:none}
.frame{overflow:hidden;touch-action:none;cursor:move;user-select:none;background:#fff}
.crop-image,.mask{position:absolute;pointer-events:none}
.mask{inset:0;border-radius:50%;box-shadow:0 0 0 500px rgba(0,0,0,.54)}
.export{position:fixed;left:-500px;top:0;width:320px;height:320px;pointer-events:none}
.actions,.field{display:flex;align-items:center;gap:18rpx}
.actions{margin-top:38rpx}
.action{flex:1;padding:0;margin:0;background:#2c2c31;color:#fafafa;border:0;border-radius:20rpx;font-size:30rpx;font-weight:550;line-height:92rpx;min-height:92rpx}
.editor .primary{background:#ff794e;color:#201009}
.field{margin-top:32rpx;padding:18rpx 0;border-bottom:1px solid #38383b;font-size:29rpx}
.nickname{border:0;flex:1;min-width:0;text-align:right;background:transparent;color:#fafafa;font-size:29rpx;min-height:66rpx;line-height:normal;margin:0;padding:0;font-weight:400}
.problem{margin-top:22rpx;font-size:26rpx;color:#ff906f}
</style>
