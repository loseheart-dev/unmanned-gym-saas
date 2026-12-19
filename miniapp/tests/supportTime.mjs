import test from 'node:test'
import assert from 'node:assert/strict'
import {supportTime} from '../src/supportTime.mjs'

test('工单与消息的 UTC、偏移时间和无时区时间统一按北京时间展示',()=>{
  for(const value of ['2026-12-31T16:03:00.123456Z','2026-12-31 16:03:00',
    '2026-12-31T16:03:00.000+00:00','2027-01-01T00:03:00+08:00',Date.parse('2026-12-31T16:03:00Z')]){
    assert.equal(supportTime(value),'01-01 00:03')
  }
  for(const value of [undefined,null,'','invalid']) assert.equal(supportTime(value),'')
})

test('仅对旧热点服务原始 JDBC 字段补回序列化偏差，不影响 SQL 和模拟消息',()=>{
  assert.equal(supportTime('2026-12-16T20:36:53.000+00:00',true),'12-17 12:36')
  assert.equal(supportTime('2026-12-17T03:04:18.889+00:00',true),'12-17 19:04')
  assert.equal(supportTime('2026-12-17T11:04:18.889000Z',true),'12-17 19:04')
  assert.equal(supportTime('2026-12-17T19:04:18+08:00',true),'12-17 19:04')
})

import {inboxRows,messageTarget} from '../src/supportTime.mjs'

test('北京时间跨年分组，旧 JDBC 偏移只修正一次，相邻同组只显示一次标题',()=>{
  const rows=inboxRows([
    {stamp:'2026-12-31T08:04:00+00:00',mid:'b13',title:'预约成功',content:'MONO · 湖畔店 · 01月01日 10:00 – 11:00'},
    {stamp:'2026-12-31T16:03:00Z'},
    {stamp:'2026-12-31T15:59:00Z'},
    {stamp:'2026-12-29T07:00:00Z'}
  ],Date.parse('2027-01-01T00:05:00+08:00'),true)
  assert.deepEqual(rows.map(r=>r.heading),['今天','','昨天','更早'])
  assert.deepEqual(rows.map(r=>r.time),['00:04','00:03','23:59','12 月 29 日'])
  assert.equal(rows[0].title,'湖畔店预约成功')
  assert.equal(rows[0].body,'今天 10:00 – 11:00')
})

test('预约、取消、退款和工单按业务标识跳转，门店通知不能伪造关联',()=>{
  assert.equal(messageTarget({mid:'b9007199254740993'}).order,'9007199254740993')
  assert.equal(messageTarget({mid:'c45'}).order,'45')
  assert.equal(messageTarget({mid:'r11'}).payment,'11')
  assert.equal(messageTarget({mid:'h3',taskId:'4'}).task,'4')
  assert.deepEqual(messageTarget({mid:'m45',title:'退款成功',content:'r42'}),{icon:'Megaphone'})
})
