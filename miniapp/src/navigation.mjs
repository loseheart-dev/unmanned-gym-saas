// 每次 navigateTo 都创建独立的页面实例。只交接本次跳转的数据，返回顺序和页面状态交给原生栈。
let pending,sequence=0
export function openScreen(view,data={},replace=false){
  if(pending)return
  const key=String(++sequence)
  pending={view,key,data}
  const options={
    url:'/pages/index?view='+view+'&key='+key,
    fail(){
      if(pending?.key!==key)return
      pending=null
      if(replace)return back()
      uni.showToast({title:'页面打开失败，请重试',icon:'none'})
    }
  }
  if(replace)uni.redirectTo(options)
  else uni.navigateTo(options)
}

export function takeScreen(query){
  if(!pending||query.view!==pending.view||query.key!==pending.key)return
  const {data}=pending
  pending=null
  return data
}

export function back(){
  if(getCurrentPages().length>1)uni.navigateBack({delta:1})
  else uni.reLaunch({url:'/pages/index'})
}

export function returnTo(view){
  const pages=getCurrentPages()
  for(let i=pages.length-2;i>=0;i--){
    const options=pages[i].options||pages[i].$page?.options
    if(options?.view===view){
      uni.navigateBack({delta:pages.length-1-i})
      return true
    }
  }
  return false
}
