import {ref,watch,type Ref} from 'vue';
import type {CatalogQuery,Product,ProductPage} from '@stellar/core';

type LoadPage=(query:CatalogQuery,cursor?:string)=>Promise<ProductPage>;

// A null query also covers the reservation-only view. No product request is sent.
export function useProductPages(query:Ref<CatalogQuery|null>,revision:Ref<string>,read:LoadPage) {
  const items=ref<Product[]>([]),cursor=ref<string>(),loading=ref(false),failed=ref(false);
  const appended=ref(false),playCategories=ref<string[]>([]);
  let generation=0, timer:ReturnType<typeof setTimeout>|undefined;
  async function load(next:boolean,quiet=false):Promise<void> {
    const input=query.value;
    if(!input||next&&(!cursor.value||loading.value))return;
    clearTimeout(timer);
    const request=++generation;
    const after=next?cursor.value:undefined;
    loading.value=true;
    failed.value=false;
    try{
      const page=await read(input,after);
      if(request!==generation)return;
      if(after&&page.nextCursor===after)throw new Error('分页标识未更新');
      const products=new Map((next?items.value:[]).map(product=>[product.id,product]));
      for(const product of page.items)products.set(product.id,product);
      if(!after)playCategories.value=page.playCategories??[];
      items.value=[...products.values()];
      cursor.value=page.nextCursor;
      appended.value=next;
    }catch(error){
      if(request===generation&&next&&(error as {code?:number})?.code===409){
        // 排序变更后旧游标已失效，仍沿用当前筛选条件从第一页重新读取。
        cursor.value=undefined;
        appended.value=false;
        return load(false);
      }
      if(request===generation&&!quiet)failed.value=true;
    }finally{
      if(request===generation)loading.value=false;
    }
  }
  watch([query,revision],([input],[previous],cleanup)=>{
    // Invalidate even during the search delay, so late pages can't repopulate a new filter.
    generation++;
    if(!input||previous?.gameId!==input.gameId||previous?.clubId!==input.clubId)playCategories.value=[];
    items.value=[];
    cursor.value=undefined;
    failed.value=false;
    appended.value=false;
    loading.value=!!input;
    if(input){
      if(input.query&&previous?.query!==input.query)timer=setTimeout(()=>void load(false),240);
      else void load(false);
    }
    cleanup(()=>{generation++;clearTimeout(timer);});
  },{immediate:true});
  return {
    items,cursor,loading,failed,appended,playCategories,
    more:()=>load(true),
    refresh:()=>load(false),
    // Periodic refresh must not reset a list while the visitor is reading later pages.
    refreshFirst:()=>{if(!appended.value&&!loading.value&&!failed.value)void load(false,true);},
  };
}
