import {ref,watch,onBeforeUnmount} from 'vue'
import {studioMedia,studioCall} from './api'
import {visiblePoll} from './visiblePoll.js'

// 与模拟页共用生命周期。切换子页只隐藏播放器，切店、退出和停止才释放采集设备。
export function useStudioCamera(store,viewing){
 const live=ref(),running=ref(false),starting=ref(false),person=ref(null),warning=ref('')
 const cameras=ref([]),cameraId=ref(''),remote=ref(''),replay=ref(''),selected=ref(''),clips=ref([])
 const uploadError=ref(''),previewError=ref('')
 let stream,recorder,cut,cycle=0,observed=0,viewer=0,history=0,selection=0
 const replace=(target,blob)=>{
  if(target.value)URL.revokeObjectURL(target.value)
  target.value=blob?URL.createObjectURL(blob):''
 }
 function stop(){
  ++cycle
  clearTimeout(cut)
  if(recorder?.state==='recording')recorder.stop()
  recorder=null
  stream?.getTracks().forEach(track=>track.stop())
  stream=null
  if(live.value)live.value.srcObject=null
  running.value=false
  starting.value=false
  observed=0
  person.value=null
 }
 async function start(){
  if(running.value||starting.value)return
  const current=++cycle
  starting.value=true
  warning.value=uploadError.value=previewError.value=''
  try{
   if(!navigator.mediaDevices?.getUserMedia)throw Error('请在 HTTPS 或本机地址开启摄像头')
   if(!window.MediaRecorder?.isTypeSupported('video/webm;codecs=vp8'))throw Error('请使用支持 WebM 录像的 Chrome 或 Edge')
   const video={width:{ideal:640},height:{ideal:480},frameRate:{ideal:18,max:24}}
   if(cameraId.value)video.deviceId={exact:cameraId.value}
   const media=await navigator.mediaDevices.getUserMedia({video,audio:false})
   if(current!==cycle){media.getTracks().forEach(t=>t.stop());return}
   stream=media
   const track=media.getVideoTracks()[0]
   track.onended=()=>{if(current===cycle){stop();warning.value='摄像头已断开'}}
   live.value.srcObject=media
   await live.value.play()
   if(current!==cycle)return
   running.value=true
   starting.value=false
   segment(current)
   publish(current)
   detect(current)
   const available=await navigator.mediaDevices.enumerateDevices()
   if(current!==cycle)return
   cameras.value=available.filter(d=>d.kind==='videoinput')
   cameraId.value=track.getSettings().deviceId||''
  }catch(e){
   if(current===cycle){stop();warning.value=e.name==='NotAllowedError'?'未获得摄像头权限':e.message}
  }
 }
 function segment(current){
  if(current!==cycle)return
  const id=store.value
  try{
   // timeslice 后续分片没有 WebM 文件头，必须单独封装才能随机回放。
   const clip=new MediaRecorder(stream,{mimeType:'video/webm;codecs=vp8',videoBitsPerSecond:700000})
   recorder=clip
   clip.ondataavailable=async e=>{
    if(!e.data.size)return
    try{
     await studioMedia(id,'clips',e.data)
     if(id===store.value)uploadError.value=''
    }catch{if(id===store.value)uploadError.value='录像未保存，请检查网络及摄像头状态'}
   }
   clip.onerror=()=>{if(current===cycle){stop();warning.value='录像已中断'}}
   clip.start()
   cut=setTimeout(()=>{
    if(current!==cycle)return
    if(clip.state==='recording')clip.stop()
    segment(current)
   },6000)
  }catch{stop();warning.value='无法开始录像'}
 }
 async function publish(current){
  const canvas=document.createElement('canvas'),ctx=canvas.getContext('2d')
  while(current===cycle){
   try{
    const v=live.value
    canvas.width=560
    canvas.height=Math.round(560*v.videoHeight/v.videoWidth)
    ctx.drawImage(v,0,0,canvas.width,canvas.height)
    const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/jpeg',.68))
    if(current!==cycle)return
    if(blob)await studioMedia(store.value,'frame',blob)
    if(current===cycle)previewError.value=''
   }catch{if(current===cycle)previewError.value='实时画面同步中断，正在重试'}
   await pause(300)
  }
 }
 const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms))
 async function detect(current){
  try{
   const detector=await (await import('./vision')).createVision()
   let previous
   while(current===cycle){
    const v=live.value
    if(!document.hidden&&v.readyState>=2&&v.currentTime!==previous){
     previous=v.currentTime
     const result=await detector.detect(v)
     if(current!==cycle)return
     observed=Date.now()
     person.value=result
    }else person.value=null
    await pause(650)
   }
  }catch{if(current===cycle)warning.value='人形检测不可用，录像继续'}
 }
 const observation=()=>!document.hidden&&running.value&&Date.now()-observed<3500?person.value:null
 async function play(name){
  const key=++selection
  selected.value=name
  replace(replay)
  if(!name)return
  try{
   const blob=await studioMedia(store.value,'clips/'+name)
   if(key===selection)replace(replay,blob)
  }catch(e){if(key===selection){selected.value='';warning.value=e.message}}
 }
 function next(){
  const i=clips.value.indexOf(selected.value)
  if(i>0&&Number(clips.value[i-1].slice(0,13))-Number(selected.value.slice(0,13))<9000)play(clips.value[i-1])
 }
 watch([store,viewing,running,selected],(_,__,cleanup)=>{
  const key=++viewer
  replace(remote)
  if(!store.value||!viewing.value||running.value||selected.value)return
  cleanup(visiblePoll(async()=>{
   try{
    const blob=await studioMedia(store.value,'frame')
    if(key!==viewer)return
    replace(remote,blob)
    previewError.value=''
   }catch{if(key===viewer){replace(remote);previewError.value='实时画面暂不可用'}}
  },350))
 })
 watch([store,viewing],(_,__,cleanup)=>{
  const key=++history
  play('')
  if(!store.value||!viewing.value)return
  cleanup(visiblePoll(async()=>{
   try{
    const items=await studioCall(store.value,'video/clips')
    if(key===history)clips.value=items
   }catch(e){if(key===history)warning.value=e.message}
  },2500))
 })
 function reset(){
  ++viewer
  ++history
  stop()
  play('')
  replace(remote)
  clips.value=[]
  warning.value=previewError.value=uploadError.value=''
 }
 watch(store,reset,{flush:'sync'})
 onBeforeUnmount(reset)
 return {live,running,starting,person,warning,uploadError,previewError,cameras,cameraId,remote,
  replay,selected,clips,play,next,start,stop,observation}
}
