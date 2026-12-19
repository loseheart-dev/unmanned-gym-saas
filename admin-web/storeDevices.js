import {ref,watch} from 'vue'
import {call,route,uid,storePhoto} from './api.js'
import {limit,readPages} from './dashboard.js'

export const deviceTypes=['LOCK','CAMERA','LIGHT','ACCESS']
export const lowBattery=row=>Number.isFinite(row.batteryPercent)&&row.batteryPercent>=0&&row.batteryPercent<=20
export const isOpen=row=>row.status==='OPEN'&&!row.admissionPaused

export function groupDevices(rows,stores){
 const groups=new Map(stores.map(store=>[String(store.id),{id:String(store.id),name:store.name,items:[]}]))
 const rank=type=>deviceTypes.includes(type)?deviceTypes.indexOf(type):deviceTypes.length
 for(const row of rows){
  const id=String(row.storeId)
  if(!groups.has(id))groups.set(id,{id,name:row.storeName||'门店 '+id,items:[]})
  groups.get(id).items.push(row)
 }
 const result=[...groups.values()].filter(g=>g.items.length)
 for(const group of result)group.items.sort((a,b)=>rank(a.deviceType)-rank(b.deviceType))
 return result
}

// 服务端只支持门店、类型、在线状态。低电量必须先读全匹配页，再计算总数和分页。
export async function batteryDevices(query,active){
 const {storeId,deviceType,onlineStatus}=query
 return (await readPages('devices',{storeId,deviceType,onlineStatus},limit(active))).filter(lowBattery)
}

export function imageSource(id,key){
 const filename=typeof key==='string'?key.split('/').pop():''
 if(!/^\d+$/.test(id)||!filename||filename==='.'||filename==='..')return ''
 return '/api/v1/app/stores/'+id+'/images/'+encodeURIComponent(filename)
}

// 每个位置按顺序尝试候选图。列表换页、换店或组件销毁时同时取消下载与释放预览。
export function useStorePhotos(sources){
 const urls=ref([])
 watch(sources,(groups,_,cleanup)=>{
  const controller=new AbortController()
  const {signal}=controller
  const owned=new Set()
  urls.value=groups.map(()=>null)
  cleanup(()=>{
   controller.abort()
   for(const url of owned)URL.revokeObjectURL(url)
  })
  groups.forEach(async (choices,index)=>{
   for(const source of choices){
    if(signal.aborted)return
    if(!source)continue
    let url
    try{
     const blob=typeof source==='string'?await storePhoto(source,signal):source
     if(signal.aborted)return
     url=URL.createObjectURL(blob)
     owned.add(url)
     const image=new Image()
     image.src=url
     await image.decode()
     if(!signal.aborted)urls.value[index]=url
     return
    }catch{
     if(url&&owned.delete(url))URL.revokeObjectURL(url)
    }
   }
   if(!signal.aborted)urls.value[index]=''
  })
 },{immediate:true})
 return urls
}

// 一次选图的网络重试复用同一个上传键。资料更新失败后无需重新上传。
const uploads=new WeakMap()
export async function uploadPhoto(storeId,file){
 let upload=uploads.get(file)
 if(!upload||upload.storeId!==storeId){
  upload={storeId,key:uid()}
  uploads.set(file,upload)
 }
 if(!upload.objectKey){
  const {data}=await call(route('stores/{storeId}/images','post'),{storeId,file},upload.key)
  if(!data?.objectKey)throw Error('照片上传失败，请重试')
  upload.objectKey=data.objectKey
 }
 return upload.objectKey
}
