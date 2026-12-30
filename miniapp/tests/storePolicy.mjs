import test from 'node:test'
import assert from 'node:assert/strict'
import {accessRule,departureRule} from '../src/bookingConfirm.mjs'
import {entryStart} from '../src/gate.mjs'
import {timerState,occupancyText} from '../src/experience.mjs'
const end='2026-12-29T00:05:00+08:00', t=Date.parse(end)
test('入场以服务端放行时间为准，兼容旧预约，零宽限不被默认值覆盖',()=>{
 const o={startAt:end,ruleSnapshot:{entryGraceMinutes:0}}
 assert.equal(entryStart(o,{}),t)
 assert.equal(entryStart(o,{accessStartsAt:new Date(t-900000).toISOString()}),t-900000)
 assert.equal(entryStart({...o,ruleSnapshot:{version:'v1.0',entryGraceMinutes:0}},{}),t-300000)
 assert.match(accessRule({entryGraceMinutes:15,exitGraceMinutes:8}),/提前 15 分钟.*8 分钟/)
})
test('离场宽限跨午夜，超时从宽限结束时起算',()=>{
 assert.equal(timerState(end,t-600000,10).urgent,true)
 assert.equal(timerState(end,t,10).time,'00:10:00')
 assert.equal(timerState(end,t+600000,10).title,'离场宽限剩余')
 assert.equal(timerState(end,t+601000,10).time,'00:00:01')
 assert.equal(timerState(end,t+601000,10).title,'已超时')
})
test('在场人数和时段名额独立，未知人数不显示空场',()=>{
 assert.equal(occupancyText({remaining:7}),'')
 assert.equal(occupancyText({estimatedOccupancy:0,availableCapacity:20},true),'在场 0 人 · 空余 20 位')
 assert.equal(occupancyText({estimatedOccupancy:6,availableCapacity:0,remaining:4},true),'在场 6 人 · 已满员')
 assert.equal(occupancyText({estimatedOccupancy:0,occupancySource:'UNKNOWN'}),'')
})
test('付款前按实际支付方式区分提前离场处理',()=>{
 assert.match(departureRule({},'TIME_FEE'),/差额原路退回/)
 assert.match(departureRule({basePricingMode:'FIXED_SLOT'}),/不退费/)
 assert.match(departureRule({},'COUNT_CARD'),/不退还已使用的次数/)
 assert.match(departureRule({},'MONTH_CARD'),/不延长月卡/)
})
