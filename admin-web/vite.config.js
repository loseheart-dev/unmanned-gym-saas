import {studioModels} from './studioModels.js'
import vue from '@vitejs/plugin-vue'
import {defineConfig} from 'vite'
const proxy={'/api/':{target:process.env.API_TARGET||'http://localhost:8080',changeOrigin:true}}
export default defineConfig({plugins:[vue(),studioModels()],server:{proxy},preview:{proxy}})
