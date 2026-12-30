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
     modelBasePath:import.meta.env.BASE_URL+'camera-models/',cacheSensitivity:0,cacheModels:false,
     filter:{enabled:false,return:false},gesture:{enabled:false},
     hand:{enabled:false},object:{enabled:false},
     body:{enabled:true,modelPath:__MONO_BODY_MODEL__,minConfidence:0.4,skipFrames:0},
     face:{enabled:false,description:{enabled:false}}
   })
 }
 await model.load()
 return {
   async detect(video){
     const result=await model.detect(video)
     if(result.error)throw Error(result.error)
     return !!result.body?.some(body=>body.score>=0.4)
   }
 }
}
