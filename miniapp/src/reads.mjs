// 只合并同一会话正在进行的只读请求。下一次刷新仍要查询最新余位和入场状态。
export function sharedReads(request){
  const pending=new Map()
  return {
    get(path){
      if(!pending.has(path)){
        const task=request(path).finally(()=>{
          if(pending.get(path)===task)pending.delete(path)
        })
        pending.set(path,task)
      }
      return pending.get(path)
    },
    clear(){pending.clear()}
  }
}
