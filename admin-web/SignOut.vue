<script setup>
import { LogOut } from '@lucide/vue'
import {
  AlertDialogRoot, AlertDialogTrigger, AlertDialogPortal, AlertDialogOverlay,
  AlertDialogContent, AlertDialogTitle, AlertDialogDescription, AlertDialogCancel, AlertDialogAction
} from 'reka-ui'
defineEmits(['confirm'])
</script>
<template>
 <AlertDialogRoot>
  <AlertDialogTrigger class="sign-out" aria-label="退出登录" title="退出登录">
   <LogOut :size="16" aria-hidden="true"/>
  </AlertDialogTrigger>
  <AlertDialogPortal>
   <AlertDialogOverlay class="scrim"/>
   <AlertDialogContent class="prompt">
    <AlertDialogTitle>退出登录？</AlertDialogTitle>
    <AlertDialogDescription>此账号将在所有设备上退出登录。</AlertDialogDescription>
    <footer>
     <AlertDialogCancel class="el-button">取消</AlertDialogCancel>
     <AlertDialogAction class="el-button el-button--danger" @click="$emit('confirm')">退出登录</AlertDialogAction>
    </footer>
   </AlertDialogContent>
  </AlertDialogPortal>
 </AlertDialogRoot>
</template>
