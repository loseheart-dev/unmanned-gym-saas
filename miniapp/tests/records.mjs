import test from 'node:test'
import assert from 'node:assert/strict'
import {billRows,filterBills,summarize,findCardUse,demoHistory,trainingRecords,duration,recordTime} from '../src/history.mjs'

test('跨页去重按类型和编号，收支包含到店净额，零额到店和卡次不重复计费',()=>{
  const paid={id:'7',kind:'VISIT',netCent:760,storeName:'MONO · 湖畔店'}
  const rows=billRows([paid,{...paid},{id:'8',kind:'VISIT',netCent:0},
    {id:'9',kind:'VISIT',netCent:0,status:'PAYMENT_DUE'},
    {id:'7',kind:'CARD_USE',countDelta:-2},{id:'8',kind:'CARD_USE',countDelta:1},
    {id:'7',kind:'CARD_PURCHASE',netCent:10800},{id:'7',kind:'CARD_REFUND',netCent:-300},
    {id:'9',kind:'BOOKING_MOVEMENT',netCent:0}])
  assert.deepEqual(summarize(rows),{visits:3,net:11260,count:-1})
  assert.deepEqual(filterBills(rows,'卡次').map(x=>[x.title,x.amount]),[['次卡扣次','−2 次'],['次卡返次','+1 次']])
  assert.deepEqual(filterBills(rows,'收支').map(x=>x.amount),['−¥7.60','−¥108.00','+¥3.00','¥0.00'])
  assert.deepEqual(filterBills(rows,'到店').map(x=>x.note),['','无额外扣款','待补缴'])
  assert.equal(rows[0].title,'湖畔店训练')
})
test('卡次详情按商家和流水 ID 查卡，保留原预约，不推断无关联流水',async()=>{
  const cards=[{merchantId:'1',id:'2'},{merchantId:'2',id:'3'},{merchantId:'2',id:'4'}]
  const data={'/member-cards':cards,'/member-cards/3/ledger':[{id:'7'}],'/member-cards/4/ledger':[{id:'9',orderId:'123'}]}
  const list=async path=>{assert.ok(path in data);return data[path]}
  const found=await findCardUse(list,'9','2')
  assert.equal(found.card.id,'4')
  assert.equal(found.row.orderId,'123')
  await assert.rejects(findCardUse(list,'unknown','2'),/未找到/)
})
test('模拟到店合并连续预约、退预付和补缴，仅计成功的关联支付',()=>{
  const at='2026-12-01T12:00:00Z'
  const pay={orderId:'1',amountCent:500,kind:'RECEIPT',status:'SUCCEEDED',completedAt:at}
  const rows=demoHistory({visits:[{id:'v',usedOrderIds:['1','2'],exitAt:at}],orders:[],ledger:[],
    payments:[pay,{...pay,orderId:'2'},{...pay,kind:'REFUND',amountCent:200},
      {...pay,orderId:null,visitId:'v',amountCent:90},{...pay,status:'FAILED'}]},'2026-12')
  assert.equal(rows.length,1)
  assert.equal(rows[0].netCent,890)
})
test('上海入场日跨月只算一次，原始秒数合计后取整，门店用编号区分',()=>{
  const a={id:'a',storeId:'1',entryAt:'2026-11-30T16:00:00Z',exitAt:'2026-11-30T16:48:48Z'}
  const b={id:'b',storeId:'2',entryAt:'2026-12-01T04:00:00Z',exitAt:'2026-12-01T04:00:38Z'}
  const c={id:'c',storeId:'2',entryAt:'2026-12-31T15:50:00Z',exitAt:'2026-12-31T16:10:00Z'}
  const stores=[{id:'1',name:'江南店'},{id:'2',name:'湖畔店'}]
  const stats=trainingRecords([a,b,b,c],stores,'2026-12')
  assert.deepEqual([stats.count,stats.activeDays,stats.hours,stats.minutes],[3,2,1,9])
  assert.equal(stats.days[0].ms,(48*60+48+38)*1000)
  assert.equal(stats.days[30].ms,1200000)
  assert.equal(stats.days[0].height,57)
  assert.ok(stats.days[30].height<57)
  assert.equal(stats.days[1].height,5)
  assert.equal(stats.rows[0].period,'23:50 – 次日 00:10')
  assert.equal(stats.rows[2].week,'周二')
  assert.equal(stats.rows[2].amount,'49')
  assert.equal(duration(stats.rows[1].ms),'38 秒')
  assert.equal(trainingRecords([c],stores,'2027-01').count,0)
  assert.equal(trainingRecords([a,b,c],stores,'2026-12','1').count,1)
  assert.equal(recordTime(a.entryAt,true),'2026 年 12 月 1 日　00:00')
})
test('闰月、在场、倒序时间与待复核记录不会虚增训练时长',()=>{
  const v={id:'1',storeId:'3',entryAt:'2024-02-29T10:00:00Z',status:'IN_STORE'}
  const stats=trainingRecords([v,{...v,id:'2',status:'LEFT',exitAt:'2024-02-29T09:59:00Z'},
    {...v,id:'3',status:'LEFT',reviewRequired:true,exitAt:'2024-02-29T10:00:25Z'}],[],'2024-02')
  assert.equal(stats.days.length,29)
  assert.equal(stats.count,1)
  assert.equal(stats.total,25000)
  assert.deepEqual(stats.rows.map(r=>r.state),['训练中','时间待核实','待复核'])
  assert.equal(trainingRecords([],[],'2025-02').days.length,28)
})
