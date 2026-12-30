const weights='/static/store-daxuecheng-2.jpg'
const cardio='/static/store-daxuecheng-3.jpg'
const studio='/static/store-daxuecheng.jpg'
const river='/static/store-jiangnan.jpg'

// 本地和云端样本的编号不同，须同时匹配编号和名称。
const samples={
  '1:湖畔店':[studio,weights,cardio],
  '2:大学城店':[cardio,weights,studio],
  '3:江南店':[river,cardio,weights],
  '1:MONO · 湖畔店':[studio,weights,cardio],
  '2:MONO · 江南店':[river,cardio,weights],
  '3:MONO · 大学城店':[cardio,weights,studio]
}
export function exampleAlbum(store){
  return {example:true,urls:samples[store.id+':'+store.name]||[]}
}

// 图片标签和预览不会带代理需要的 Authorization。只向本服务的门店资源接口发送令牌。
export function photoLibrary(base,download,release){
  const files=new Map()
  function load(id,key,auth){
    if(!auth||!/^\d+$/.test(id)||!/^stores\/\d+\/\d{8}\/[a-f0-9]{32}\.(jpg|png|webp)$/.test(key))return
    const url=base+'/api/v1/app/stores/'+id+'/images/'+key.split('/').pop()
    if(files.has(url))return files.get(url)
    const pending=download({url,header:{Authorization:'Bearer '+auth},timeout:10000})
      .then(({statusCode,tempFilePath})=>{
        if(statusCode===200 && tempFilePath)return tempFilePath
        if(tempFilePath)release(tempFilePath)
      }).catch(()=>null).then(path=>{
        if(!path&&files.get(url)===pending)files.delete(url)
        return path
      })
    files.set(url,pending)
    return pending
  }
  return {
    async album(store,images,auth,coverOnly=false){
      const keys=[...new Set(images||[])]
      const selected=coverOnly?keys.slice(0,1):keys
      const urls=(await Promise.all(selected.map(key=>load(store.id,key,auth)))).filter(Boolean)
      if(urls.length)return {example:false,urls}
      const local=selected.filter(key=>[weights,cardio,studio,river].includes(key))
      return local.length?{example:true,urls:local}:exampleAlbum(store)
    },
    clear(){
      for(const pending of files.values())pending.then(path=>{if(path)release(path)})
      files.clear()
    }
  }
}
