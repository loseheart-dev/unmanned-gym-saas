import {createApp} from 'vue'
import ElementPlus from 'element-plus'
import zh from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import './mono.css'
import './style.css'
import App from './App.vue'
createApp(App).use(ElementPlus,{locale:zh}).mount('#app')
