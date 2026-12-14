import type {Directive} from 'vue';
import {ElMessage} from 'element-plus';

const cleanups=new WeakMap<HTMLElement,()=>void>();
/** Let a short tap open the row. A hold copies only the selected field, never the surrounding row. */
export const vCopyOnHold:Directive<HTMLElement,string|undefined>={
  mounted(el,binding){
    let startX=0,startY=0,timer:number|undefined,ignoreClick=false;
    el.dataset.copyValue=binding.value||'';
    function cancel(){window.clearTimeout(timer);}
    function press(e:PointerEvent){
      cancel();
      ignoreClick=false;
      const value=el.dataset.copyValue;
      if(!value||!e.isPrimary||e.button!==0)return;
      startX=e.clientX;startY=e.clientY;
      timer=window.setTimeout(async()=>{
        ignoreClick=true;
        try{await navigator.clipboard.writeText(value);ElMessage.success('已复制');}
        catch{ElMessage.info('请选中文字后复制');}
      },550);
    }
    function move(e:PointerEvent){if(Math.hypot(e.clientX-startX,e.clientY-startY)>8)cancel();}
    function click(e:MouseEvent){if(ignoreClick&&e.detail){ignoreClick=false;e.preventDefault();e.stopImmediatePropagation();}}
    const events=new AbortController();
    const options={signal:events.signal};
    el.addEventListener('pointerdown',press,options);
    el.addEventListener('pointermove',move,options);
    for(const event of ['pointerup','pointerleave','pointercancel'])el.addEventListener(event,cancel,options);
    el.addEventListener('click',click,{capture:true,...options});
    cleanups.set(el,()=>{cancel();events.abort();});
  },
  updated(el,binding){el.dataset.copyValue=binding.value||'';},
  unmounted(el){cleanups.get(el)?.();cleanups.delete(el);}
};
