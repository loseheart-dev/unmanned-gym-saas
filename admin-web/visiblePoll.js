// 只调度可见页面的只读刷新。门禁观察、录像切片和上传由各自的生命周期控制。
export function visiblePoll(read,delay){
 let timer,running=false,stopped=false
 async function run(){
  clearTimeout(timer)
  if(stopped||document.hidden||running)return
  running=true
  try{await read()}
  finally{
   running=false
   if(!stopped&&!document.hidden)timer=setTimeout(run,delay)
  }
 }
 document.addEventListener('visibilitychange',run)
 run()
 return ()=>{
  stopped=true
  clearTimeout(timer)
  document.removeEventListener('visibilitychange',run)
 }
}
