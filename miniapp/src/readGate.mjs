// H5-only fallback for showing both ends on one laptop. Images never leave the page.
export async function readGate(){
  const file=await new Promise(resolve=>{
    const picker=document.createElement('input')
    picker.type='file'
    picker.accept='image/png,image/jpeg,image/webp'
    picker.onchange=()=>resolve(picker.files[0])
    picker.oncancel=()=>resolve(null)
    picker.click()
  })
  if(!file)return ''
  if(file.size>10*1024*1024)throw Error('请选择 10 MB 以内的入口码图片')
  const {default:decode}=await import('jsqr')
  const bitmap=await createImageBitmap(file)
  try{
    const canvas=document.createElement('canvas')
    const ratio=Math.min(1,1800/Math.max(bitmap.width,bitmap.height))
    canvas.width=Math.round(ratio*bitmap.width)
    canvas.height=Math.round(ratio*bitmap.height)
    const context=canvas.getContext('2d')
    context.drawImage(bitmap,0,0,canvas.width,canvas.height)
    const pixels=context.getImageData(0,0,canvas.width,canvas.height)
    const qr=decode(pixels.data,canvas.width,canvas.height)
    if(!qr)throw Error('未识别到入口码')
    return qr.data
  }finally{bitmap.close()}
}
