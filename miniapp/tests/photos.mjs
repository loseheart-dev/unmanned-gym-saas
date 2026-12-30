import test from 'node:test'
import assert from 'node:assert/strict'
import {existsSync} from 'node:fs'
import {exampleAlbum,photoLibrary} from '../src/photos.mjs'

const lake={id:'1',name:'MONO · 湖畔店'}
const origin='https://unit.invalid'
const key='stores/17/20261217/'+'a'.repeat(32)+'.jpg'

test('三家联调店的示例相册能区分封面，其他门店不按 ID 套图',()=>{
  const covers=new Set()
  for(const [index,name] of ['湖畔店','江南店','大学城店'].entries()){
    const album=exampleAlbum({id:String(index+1),name:'MONO · '+name})
    assert.equal(album.example,true)
    assert.equal(new Set(album.urls).size,3)
    for(const url of album.urls)assert.ok(existsSync(new URL('../src'+url,import.meta.url)))
    covers.add(album.urls[0])
  }
  assert.equal(covers.size,3)
  assert.deepEqual(exampleAlbum({id:'1',name:'其他门店'}).urls,[])
  assert.deepEqual(exampleAlbum({...lake,id:'4'}).urls,[])
})

test('商家文件使用鉴权下载，列表与详情共享文件，跨域输入拿不到凭证',async()=>{
  const requests=[],released=[]
  const library=photoLibrary(origin,async options=>{
    requests.push(options)
    return {statusCode:200,tempFilePath:'wxfile://temp-'+requests.length}
  },path=>released.push(path))
  const images=[key,key,'https://other.invalid/img','stores/17/../../malicious',key.replace('jpg','webp')]
  const [cover,album]=await Promise.all([library.album(lake,images,'test',true),library.album(lake,images,'test')])
  assert.equal(requests.length,2)
  assert.equal(requests[0].url,origin+'/api/v1/app/stores/1/images/'+key.split('/').pop())
  assert.deepEqual(requests[0].header,{Authorization:'Bearer test'})
  assert.deepEqual(cover,{example:false,urls:['wxfile://temp-1']})
  assert.deepEqual(album,{example:false,urls:['wxfile://temp-1','wxfile://temp-2']})
  library.clear()
  await Promise.resolve()
  assert.deepEqual(released,album.urls)
})

test('网络或鉴权失败不会留下坏图缓存，无凭证不发送下载请求',async()=>{
  let count=0
  const library=photoLibrary(origin,async()=>{
    count++
    if(count===1)throw Error('offline')
    return {statusCode:count===2?404:200,tempFilePath:'wxfile://image'}
  },()=>{})
  for(const auth of ['','test','test'])assert.deepEqual(await library.album(lake,[key],auth),exampleAlbum(lake))
  assert.deepEqual(await library.album(lake,[key],'test'),{example:false,urls:['wxfile://image']})
  assert.equal(count,3)
})

test('云端样本无图时使用对应门店示例图，真实照片优先',async()=>{
  const library=photoLibrary(origin,async()=>({statusCode:200,tempFilePath:'wxfile://real'}),()=>{})
  for(const [id,name,localId] of [[1,'湖畔店',1],[2,'大学城店',3],[3,'江南店',2]]){
    const store={id,name}
    assert.deepEqual(await library.album(store,[],'test',true),exampleAlbum({id:localId,name:'MONO · '+name}))
    assert.deepEqual(await library.album(store,[key],'test',true),{example:false,urls:['wxfile://real']})
  }
})
