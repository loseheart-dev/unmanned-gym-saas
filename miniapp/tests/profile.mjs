import test from 'node:test'
import assert from 'node:assert/strict'
import {cropRect, shiftCrop, profileChanges} from '../src/profile.mjs'
import {simulate} from '../src/demo.mjs'

test('crop preview and export share a bounded square when moving and zooming', () => {
  const landscape = {width:900,height:600}
  const start = cropRect(landscape)
  assert.deepEqual(start,{x:150,y:0,size:600})
  assert.deepEqual(shiftCrop(landscape,start,2),{x:300,y:150,size:300})
  assert.deepEqual(shiftCrop(landscape,start,3,999,-999),{x:0,y:400,size:200})
  assert.deepEqual(cropRect({width:500,height:1200}),{x:0,y:350,size:500})
})

test('editing a single field preserves the other field and rejects empty saves', () => {
  const profile = {nickname:'小叶',avatarData:'previous'}
  assert.deepEqual(profileChanges(profile,' 小林 ','previous'),{nickname:'小林'})
  assert.deepEqual(profileChanges(profile,'小叶','next'),{avatarData:'next'})
  assert.deepEqual(profileChanges({},'','first'),{avatarData:'first'})
  for(const invalid of [' ', '小叶', 'x'.repeat(65), 'a\nb']) {
    assert.throws(()=>profileChanges(profile,invalid,'previous'))
  }
})

test('demo account never prompts, keeps avatar through login and phone updates', () => {
  let data
  globalThis.uni={getStorageSync:()=>structuredClone(data),setStorageSync:(_,value)=>{data=structuredClone(value)}}
  assert.equal(simulate('/me').needsProfile,false)
  simulate('/me',{nickname:'新昵称',avatarData:'photo'},'POST')
  simulate('/me/phone-binding',{},'DELETE')
  assert.equal(simulate('/auth/wechat-login').customer.nickname,'新昵称')
  assert.equal(simulate('/me').avatarData,'photo')
})
