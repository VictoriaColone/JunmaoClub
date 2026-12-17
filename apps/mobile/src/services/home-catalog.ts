import type {ClubOption,ServiceType} from '@stellar/core';
import {gestureAxis,type TouchPoint} from './gesture-axis';

export type CatalogFeed = 'recommended'|'following';
export const homeTabs=[
  {id:'recommended',label:'招募'},
  {id:'clubs',label:'推荐'},
  {id:'members',label:'大神'},
  {id:'following',label:'收藏'},
] as const;
export type HomeTab=typeof homeTabs[number]['id'];
export function isProductFeed(tab:HomeTab):tab is CatalogFeed {
  return tab==='recommended'||tab==='following';
}
export function homeIndex(tab:HomeTab){return homeTabs.findIndex(item=>item.id===tab);}
export function emptyFilters(){
  return {serviceType:'hourly' as ServiceType,gameId:'all',search:'',clubIds:[] as string[]};
}
export type CatalogFilters=ReturnType<typeof emptyFilters>;
export function homeFilters(){return {recommended:emptyFilters(),following:emptyFilters()};}

export const VISIBLE_OPTIONS = 3;

// Keep selected options within reach without changing the overall ranking.
export function catalogShortcuts<T extends {id:string}>(options:T[],selected:string[]){
  if(options.length<=VISIBLE_OPTIONS)return options;
  const valid=new Set(options.map(option=>option.id));
  const ids=new Set(selected.filter(id=>valid.has(id)).slice(0,VISIBLE_OPTIONS));
  for(const option of options){
    if(ids.size===VISIBLE_OPTIONS)break;
    ids.add(option.id);
  }
  return options.filter(option=>ids.has(option.id));
}

// Only the header is outside the native swiper. Keep swipes on the tabs one page at a time.
type SwipeEvent={touches:ArrayLike<TouchPoint>;changedTouches:ArrayLike<TouchPoint>};
export function createFeedSwipe(current:()=>HomeTab|null,select:(next:HomeTab)=>void){
  let origin:TouchPoint|undefined;
  let feed:HomeTab|null;
  let axis:'x'|'y'|null;
  function cancel(){origin=undefined;}
  return {
    start(e:SwipeEvent){
      feed=current();
      origin=feed&&e.touches.length===1?e.touches[0]:undefined;
      axis=null;
    },
    move(e:SwipeEvent){
      if(!origin)return;
      if(e.touches.length!==1){cancel();return;}
      axis??=gestureAxis(origin,e.touches[0]);
      if(axis==='y')cancel();
    },
    end(e:SwipeEvent){
      const start=origin;
      cancel();
      const finish=e.changedTouches[0];
      if(!start||!finish||e.touches.length||current()!==feed)return;
      const dx=finish.clientX-start.clientX,dy=finish.clientY-start.clientY;
      if(Math.abs(dx)<48||Math.abs(dx)<Math.abs(dy)*1.6)return;
      if(!feed)return;
      const next=homeTabs[homeIndex(feed)+(dx<0?1:-1)];
      if(next)select(next.id);
    },
    cancel,
  };
}

export function toggleClub(ids:string[], id:string) {
  if (ids.includes(id)) return ids.filter(value=>value!==id);
  return [...ids,id];
}

// null allows every club. An empty following list must never turn into an unfiltered feed.
export function catalogScope(feed:CatalogFeed, selection:string[], followed:string[]):string[]|null {
  if (feed==='recommended') return selection.length ? selection : null;
  return selection.length ? selection.filter(id=>followed.includes(id)) : followed;
}

// Both public directories arrive in the platform's advertising order. Never re-sort on the client.
export const DIRECTORY_PAGE_SIZE=10;
export function searchClubs<T extends ClubOption>(clubs:T[],keyword:string){
  const query=keyword.trim().toLowerCase();
  return query?clubs.filter(club=>club.name.toLowerCase().includes(query)||club.clubNo.includes(query)):clubs;
}
