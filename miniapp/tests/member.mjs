import test from 'node:test'
import assert from 'node:assert/strict'
import {trainingSummary,cardState,covers} from '../src/member.mjs'

test('中国时区按入场日统计，同日去重，忽略未离场和倒序记录',()=>{
  const latest={entryAt:'2026-11-30T17:00Z',exitAt:'2026-11-30T18:00Z'}
  const visits=[latest,{entryAt:'2026-11-30T15:00Z',exitAt:'2026-11-30T16:10Z'},
    {entryAt:'2026-11-30T16:00Z',exitAt:'2026-11-30T16:30Z'},
    {entryAt:latest.entryAt},{entryAt:latest.exitAt,exitAt:latest.entryAt}]
  assert.deepEqual(trainingSummary(visits,'2026-12'),{count:2,days:1,minutes:90,latest})
  assert.equal(trainingSummary([],'2026-12').latest,null)
})
test('同一商家、有效时段、状态及余次共同决定能否用卡',()=>{
  const slot={startAt:'2026-12-16T10:00Z',endAt:'2026-12-16T11:00Z'}
  const now=Date.parse(slot.startAt)
  const card={merchantId:'1',remainingCount:null,validFrom:slot.startAt,validTo:'2026-12-16T11:01Z',status:'ACTIVE'}
  assert.equal(covers(card,'1',slot,now),true)
  assert.equal(covers(card,'2',slot,now),false)
  for(const patch of [{remainingCount:0},{status:'FROZEN'},{validTo:slot.endAt},{isExpired:true},{validFrom:slot.endAt}]){
    assert.equal(covers({...card,...patch},'1',slot,now),false)
  }
  assert.equal(cardState(card,Date.parse(card.validTo)),'EXPIRED')
})

test('月卡不按剩余次数判断用尽',()=>{
  assert.equal(cardState({status:'ACTIVE',cardType:'MONTH_CARD',remainingCount:0,validTo:'2030-01-01'},Date.parse('2026-01-01')),'ACTIVE')
})
