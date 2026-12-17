import {Human} from '@vladmandic/human'

function backend(){
 const gl=document.createElement('canvas').getContext('webgl2')
 if(!gl)return 'cpu'
 const info=gl.getExtension('WEBGL_debug_renderer_info')
 const software=info&&/swiftshader|llvmpipe|software/i.test(gl.getParameter(info.UNMASKED_RENDERER_WEBGL))
 gl.getExtension('WEBGL_lose_context')?.loseContext()
 return software?'cpu':'webgl'
}
let model
export async function createVision(){
 if(!model){
   model=new Human({
     backend:backend(),
     modelBasePath:'/camera-models/',cacheSensitivity:0,cacheModels:false,
     filter:{enabled:false,return:false},gesture:{enabled:false},
     hand:{enabled:false},object:{enabled:false},
     body:{enabled:true,minConfidence:0.4,skipFrames:0},
     face:{enabled:false,detector:{maxDetected:2,skipFrames:0,minConfidence:0.6},
       description:{enabled:true,skipFrames:0,skipTime:0},
       iris:{enabled:false},emotion:{enabled:false}}
   })
 }
 await model.load()
 return {
   async detect(video,face){
     const result=await model.detect(video,{face:{enabled:face}})
     if(result.error)throw Error(result.error)
     const faces=result.face||[]
     // The inference engine caches its last result. Retain only a temporary private copy.
     const sample=face&&faces.length===1&&faces[0].embedding?.length?faces[0].embedding.slice():null
     for(const row of faces)row.embedding?.fill(0)
     return {person:!!result.body?.some(body=>body.score>=0.4)||faces.length>0,
       sample}
   },
   matches:(a,b)=>a?.length>0&&a.length===b?.length&&model.match.similarity(a,b)>=0.6
 }
}
