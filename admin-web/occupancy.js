const format=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',hour:'2-digit',minute:'2-digit',hourCycle:'h23'})
export const localTime=value=>format.format(new Date(value))
export function reading(bucket,coverageOnly){
 if(bucket.coverage==='FUTURE')return {text:'·',level:null,description:'尚未到时'}
 if(!coverageOnly){
  const peak=bucket.peakOccupancy
  return peak==null?{text:'–',level:null,description:'暂无在场数据'}:{text:peak,level:peak,description:(bucket.coverage==='PARTIAL'?'已采样峰值 ':'峰值 ')+peak+' 人'}
 }
 const samples=bucket.observedSamples
 if(!samples||!bucket.expectedSamples)return {text:'–',level:null,description:'无采样记录'}
 const ratio=Math.min(1,samples/bucket.expectedSamples)
 return {text:Math.round(ratio*100)+'%',level:ratio,description:'采样覆盖 '+Math.round(ratio*100)+'%'}
}
