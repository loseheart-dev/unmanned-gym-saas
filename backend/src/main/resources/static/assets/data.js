'use strict';
const $=id=>document.getElementById(id), url='/api/v1/admin/demo-data';
const labels={name:'名称',address:'地址',description:'介绍',nickname:'昵称',price_cent:'售价（分）',status:'状态',created_at:'创建时间',start_at:'开始时间',end_at:'结束时间',amount_cent:'金额（分）',order_no:'订单号',payment_no:'支付单号',kind:'类型',capacity:'容量',reserved_count:'已预约',remaining_count:'剩余次数',total_count:'总次数',score_delta:'积分变化',credit_score:'信用分',title:'标题',content:'正文',reason:'原因',paid_cent:'已付（分）',balance_cent:'余额（分）',slot_price_cent:'时段价格（分）',entry_at:'进场时间',exit_at:'离场时间',cancel_reason:'取消原因',card_type:'卡类型',service_phone:'服务电话',open_time:'开门时间',close_time:'关门时间',is_24h:'全天营业',benefit_type:'权益类型'};
let secret='',catalog={},table='',offsets=[0],record='';
function labelFor(r){
  const [name,col]=r.field.split('.');
  return (catalog[name]||name)+' #'+r.id+' · '+(labels[col]||col);
}
let token='', rows=[], page=0, batch=null;
const note=(message,error=false)=>{$('status').textContent=message;$('status').className=error?'error':''};
async function request(path,body){
  const res=await fetch(path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token,'X-Mono-Owner-Key':secret}:{})},body:JSON.stringify(body),cache:'no-store',redirect:'error'});
  const result=await res.json();
  if(!res.ok||result.code!=='OK'){
    if(res.status===401&&token) logout();
    throw Error(result.code==='PREVIEW_STALE'?'数据已变化或预览已过期，请重新登录获取最新数据。':result.message||'请求未完成，请检查服务状态');
  }
  return result.data;
}
function logout(){
  token='';secret='';rows=[];table='';record='';offsets=[0];$('lookup').value='';batch=null;$('login').reset();$('login').hidden=false;
  $('work').hidden=$('grid').hidden=$('logout').hidden=true;
  $('rows').replaceChildren();$('changes').replaceChildren();$('confirm').close();$('search').value='';note('');
}
function task(id,fn){
  $(id).onclick=async()=>{
    $(id).disabled=true;
    try{await fn()}catch(e){note(e.message,true)}finally{$(id).disabled=false;update()}
  };
}
function update(){
  const n=rows.filter(r=>r.original!==r.value).length;
  $('preview').textContent=n?'预览修改（'+n+'）':'预览修改';
  $('preview').disabled=$('reset').disabled=!n;
}
function line(body,r,edit){
  const tr=body.insertRow(), label=labelFor(r);
  tr.insertCell().textContent=label;const code=document.createElement('code');code.textContent=r.field;tr.cells[0].append(code);tr.insertCell().textContent=r.original??'NULL';
  const cell=tr.insertCell();
  if(!edit){cell.textContent=r.value??'NULL';return}
  const input=document.createElement('textarea');input.rows=1;input.value=r.value??'';input.disabled=r.value===null;input.setAttribute('aria-label',label);
  if(r.field.endsWith('_cent'))input.inputMode='numeric';
  const mark=()=>tr.classList.toggle('changed',r.original!==r.value);
  input.oninput=()=>{r.value=input.value;mark();update()};cell.append(input);mark();
  const box=document.createElement('input'),caption=document.createElement('label');
  box.type='checkbox';box.checked=r.value===null;
  box.onchange=()=>{input.disabled=box.checked;r.value=box.checked?null:input.value;mark();update()};
  caption.append(box,' 设为 NULL');cell.append(caption);
}
function draw(){
  const term=$('search').value.trim().toLowerCase();
  const filtered=rows.filter(r=>[r.id,r.original,r.value,r.field,labelFor(r)].join(' ').toLowerCase().includes(term));
  const pages=Math.max(1,Math.ceil(filtered.length/12));page=Math.max(0,Math.min(page,pages-1));
  $('rows').replaceChildren();filtered.slice(page*12,page*12+12).forEach(r=>line($('rows'),r,true));
  $('count').textContent='共 '+filtered.length+' 项 · '+(page+1)+' / '+pages+' 页';
  $('prev').disabled=page===0;$('next').disabled=page===pages-1;update();
}
async function load(){
  const path=url+'?table='+encodeURIComponent(table)+'&after='+offsets.at(-1)+(record?'&id='+encodeURIComponent(record):'');
  const data=await request(path);
  rows=data;page=0;$('search').value='';draw();
  const ids=[...new Set(rows.map(r=>r.id))];
  $('range').textContent=ids.length?'记录 '+ids.join('、'):'没有匹配记录';
  $('earlier').disabled=offsets.length<2;$('later').disabled=ids.length<10;$('work').hidden=$('grid').hidden=$('logout').hidden=false;
  $('login').hidden=true;
}
$('login').onsubmit=async evt=>{
  evt.preventDefault();const form=evt.target,button=form.querySelector('button');button.disabled=true;
  try{
    const {username,password,key}=Object.fromEntries(new FormData(form));
    const auth=await request('/api/v1/admin/auth/login',{username,password});
    secret=key;
    token=auth.accessToken;form.reset();catalog=await request(url+'/tables');
    $('category').replaceChildren(...Object.entries(catalog).map(([key,title])=>new Option(title,key)));
    table=$('category').value;await load();note('时间按 UTC 填写，金额单位为分。一次可导入多条记录。');
  }catch(e){logout();note(e.message,true)}finally{button.disabled=false}
};
async function navigate(next,stack,id){
  const old=[table,offsets,record];
  if(rows.some(r=>r.original!==r.value)&&!confirm('离开将丢弃未提交的修改，是否继续？')){$('category').value=table;return}
  table=next;offsets=stack;record=id;
  try{await load();note('')}catch(err){[table,offsets,record]=old;$('category').value=table;note(err.message,true)}
}
$('category').onchange=()=>{$('lookup').value='';navigate($('category').value,[0],'')};
$('find').onclick=()=>navigate(table,[0],$('lookup').value);
$('earlier').onclick=()=>navigate(table,offsets.slice(0,-1),'');
$('later').onclick=()=>navigate(table,[...offsets,rows.at(-1).id],'');
$('search').oninput=()=>{page=0;draw()};
$('prev').onclick=()=>{page--;draw()};$('next').onclick=()=>{page++;draw()};
$('logout').onclick=logout;
$('reset').onclick=()=>{rows.forEach(r=>r.value=r.original);draw();note('已撤销未提交的修改。')};
$('download').onclick=()=>{
  const a=document.createElement('a');a.href=URL.createObjectURL(new Blob([JSON.stringify(rows,null,2)],{type:'application/json'}));
  a.download='mono-'+table+'-'+(rows[0]?.id||0)+'.json';a.click();setTimeout(()=>URL.revokeObjectURL(a.href),1000);
};
$('upload').onclick=()=>$('file').click();
$('file').onchange=async e=>{
  if(rows.some(r=>r.original!==r.value)){e.target.value='';return note('请先提交或撤销当前修改。',true)}
  const file=e.target.files[0];e.target.value='';if(!file)return;
  try{
    if(file.size>524288)throw Error('文件不能超过 512 KB');
    const edits=JSON.parse(await file.text());
    if(!Array.isArray(edits)||!edits.length||edits.length>500)throw Error('请选择包含 1 至 500 项的 JSON 数组');
    await review(edits);
  }catch(err){note(err instanceof SyntaxError?'JSON 格式错误':err.message,true)}
};
async function review(changes){
  const result=await request(url+'/preview',changes);batch=result.batchId;
  if(!batch)return note('没有变化');
  $('changes').replaceChildren();result.changes.forEach(r=>line($('changes'),r,false));
  $('warning').textContent='将写入 '+result.changes.length+' 项修改。直接改账不会自动调整关联流水，请核对全部关联记录。预览 15 分钟内有效。';
  $('confirm').showModal();
}
task('preview',()=>review(rows.filter(r=>r.original!==r.value)));
$('back').onclick=()=>$('confirm').close();
task('apply',async()=>{
  try{
    await request(url+'/'+batch+'/apply',{});batch=null;
    try{await load();note('修改已保存。')}catch{logout();note('修改已保存，请重新登录查看。')}
  }finally{$('confirm').close()}
});
