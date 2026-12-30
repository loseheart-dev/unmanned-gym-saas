<script setup>
import {computed, onBeforeUnmount, ref} from 'vue'
import {request, token} from '../api'

const emit = defineEmits(['close','saved','expired'])
const phone = ref(''), input = ref(''), issued = ref(null), error = ref(''), busy = ref(false)
const valid = computed(() => /^1[3-9][0-9]{9}$/.test(phone.value))
const ready = computed(() => valid.value && !!issued.value && /^[0-9]{6}$/.test(input.value))
let timer, disposed = false
function clearCode(){
  clearTimeout(timer)
  issued.value = null
  input.value = ''
  error.value = ''
}
function changePhone(event){
  const value = event.detail.value
  if(phone.value !== value) clearCode()
  phone.value = value
}
function dismiss(){
  if(!busy.value) emit('close')
}
async function submit(confirm){
  if(busy.value || !valid.value || (confirm && !ready.value)) return
  busy.value = true
  error.value = ''
  try {
    if(confirm){
      const result = await request('/me/phone-binding',{
        phone:phone.value, phoneCode:input.value, challengeId:issued.value.challengeId
      })
      if(!disposed) emit('saved',result)
    }else{
      const challenge = await request('/me/phone-binding/challenge',{phone:phone.value})
      if(disposed) return
      clearCode()
      issued.value = challenge
      timer = setTimeout(()=>{
        clearCode()
        error.value = '验证码已过期，请重新获取'
      }, challenge.expiresIn*1000)
    }
  }catch(e){
    if(!disposed){
      if(!token()) emit('expired')
      else error.value = e.message
    }
  }finally{
    busy.value = false
  }
}
onBeforeUnmount(()=>{disposed=true; clearCode()})
</script>

<template>
  <view class="shade" role="dialog" aria-label="绑定手机号">
    <view class="scrim" @touchmove.stop.prevent @tap="dismiss"/>
    <view class="editor">
      <view class="heading">绑定手机号</view>
      <view class="field">
        <text>手机号</text>
        <input class="nickname" type="number" aria-label="手机号" :value="phone" @input="changePhone"
          maxlength="11" :disabled="busy" :cursor-spacing="180" placeholder="11 位手机号" @confirm="submit(false)"/>
      </view>
      <view v-if="issued" class="code">
        <text>模拟验证码</text><text class="digits" selectable>{{issued.code}}</text>
        <button class="resend" :disabled="busy" @tap="submit(false)">重新获取</button>
      </view>
      <view v-if="issued" class="field">
        <text>验证码</text>
        <input class="nickname" type="number" aria-label="验证码" v-model="input" maxlength="6" :disabled="busy"
          :cursor-spacing="112" placeholder="输入上方 6 位数字" @confirm="submit(true)"/>
      </view>
      <view v-if="error" class="problem" role="alert">{{error}}</view>
      <view class="actions">
        <button class="action" :disabled="busy" @tap="dismiss">取消</button>
        <button class="action primary" :loading="busy" :disabled="busy || (issued ? !ready : !valid)"
          @tap="submit(!!issued)">{{issued?'确认绑定':'获取验证码'}}</button>
      </view>
    </view>
  </view>
</template>

<style scoped>
@import './editor.css';
.code{display:flex;align-items:center;gap:10px;margin-top:12px;color:#c8c8cb;font-size:14px}
.digits{font-size:21px;letter-spacing:2px;color:#ff865a;font-weight:600;font-variant-numeric:tabular-nums}
.resend{margin:0 0 0 auto;min-height:40px;line-height:40px;color:#fafafa;background:none;padding:0;font-size:14px}
.resend::after{border:none}
.primary[disabled]{opacity:.5}
</style>
