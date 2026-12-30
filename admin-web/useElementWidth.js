import {ref,watch} from 'vue'

// Drawers and report panels can be much narrower than the viewport.
export function useElementWidth(element){
 const width=ref(0)
 watch(element,(node,_,cleanup)=>{
  if(!node)return
  const observer=new ResizeObserver(([entry])=>{width.value=entry.contentRect.width})
  observer.observe(node)
  cleanup(()=>observer.disconnect())
 },{flush:'post'})
 return width
}
