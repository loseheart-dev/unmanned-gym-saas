<script setup>
import MonoIcon from './MonoIcon.vue'
import {ref,watch} from 'vue'
const props=defineProps({album:{type:Object,required:true},compact:Boolean,short:Boolean,name:String})
const index=ref(0),expanded=ref(false)
watch(()=>props.album,()=>{index.value=0})
function preview(src){
  // 包内示例图直接在页面内预览，放大时仍保留来源标记。
  if(props.album.example){expanded.value=true;return}
  uni.previewImage({current:src,urls:props.album.urls})
}
</script>

<template>
  <view class="gallery" :class="{compact,short}">
    <swiper v-if="album.urls.length>1" class="picture" circular :autoplay="!compact&&!expanded" :interval="4500"
      :current="index" @change="index=$event.detail.current">
      <swiper-item v-for="src in album.urls" :key="src">
        <image class="picture" mode="aspectFill" :src="src" @tap="preview(src)" role="button" aria-label="预览场馆照片"/>
      </swiper-item>
    </swiper>
    <image v-else-if="album.urls.length" class="picture" mode="aspectFill" :src="album.urls[0]"
      @tap="preview(album.urls[0])" role="button" aria-label="预览场馆照片"/>
    <view v-if="album.example" class="tag">示例图</view>
    <view v-if="compact" class="photo-caption">
      <text class="store-name">{{name}}</text><text v-if="album.urls.length>1" class="position">{{index+1}} / {{album.urls.length}}</text>
    </view>
    <view v-else-if="album.urls.length>1" class="tag count">{{index+1}} / {{album.urls.length}}</view>
    <view v-if="expanded" class="viewer" role="dialog" aria-label="场馆示例图" @touchmove.stop.prevent>
      <swiper class="full" circular :current="index" @change="index=$event.detail.current">
        <swiper-item v-for="src in album.urls" :key="src">
          <image class="full" mode="aspectFit" :src="src" @tap="expanded=false"/>
        </swiper-item>
      </swiper>
      <view class="counter">示例图　{{index+1}} / {{album.urls.length}}</view>
      <view class="close" role="button" aria-label="关闭预览" @tap="expanded=false">
        <MonoIcon name="X" :size="26"/>
      </view>
    </view>
  </view>
</template>

<style scoped>
.gallery{position:relative;overflow:hidden}
.picture{display:block;width:100%;height:202px}
.compact{border-radius:19px}
.short{border-radius:13px}
.short .picture{height:154px}
.photo-caption{position:absolute;inset:0;display:flex;align-items:flex-end;justify-content:space-between;gap:12px;padding:17px;pointer-events:none;background:linear-gradient(0deg,#000b,transparent 60%)}
.store-name{font-size:18px;font-weight:700;overflow-wrap:anywhere;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.position{font-size:12px;color:#ddd;white-space:nowrap}
.tag{position:absolute;top:10px;left:11px;color:white;background:rgba(0,0,0,.68);border-radius:10px;padding:2px 8px;font-size:11px;pointer-events:none}
.count{left:auto;right:11px}
.viewer{position:fixed;z-index:30;top:0;right:0;bottom:0;left:0;background:#080809}
/* #ifdef H5 */
.viewer{top:var(--window-top)}
/* #endif */
.full{display:block;width:100%;height:100%}
.counter,.close{position:absolute;top:env(safe-area-inset-top);height:48px;display:flex;align-items:center}
.counter{left:18px;color:white;font-size:13px}
.close{right:5px;width:48px;justify-content:center}

</style>
