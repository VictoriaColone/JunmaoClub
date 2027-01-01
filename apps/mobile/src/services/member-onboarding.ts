import {canServe, serviceTypeLabels, type Application, type ClubOption, type Game, type Player, type ServiceType} from '@stellar/core';

export type SearchKey='clubId'|'clubName'|'game'|'service';
export type SearchChoice={id:string;name:string;clubNo?:string};
export type Selection={clubId:string;clubName:string;game:string;service:string};
export const services=[{id:'hourly',name:serviceTypeLabels.hourly},{id:'escort',name:serviceTypeLabels.escort}] as const;

export function searchKey(value:string){
  return value.trim().normalize('NFKC').replace(/\s+/g,' ').toLowerCase();
}
export function matchClub(clubs:ClubOption[],key:'clubId'|'clubName',text:string){
  const query=searchKey(text);
  const club=query?clubs.find(c=>searchKey(key==='clubId'?c.clubNo:c.name)===query):undefined;
  if(club)return {clubId:club.clubNo,clubName:club.name};
  return {clubId:key==='clubId'?text:'',clubName:key==='clubName'?text:''};
}

export function searchChoices(field:SearchKey,text:string,clubs:ClubOption[],games:Game[]):SearchChoice[]{
  const query=searchKey(text);
  if(field==='clubId'||field==='clubName')return clubs.filter(c=>searchKey(field==='clubId'?c.clubNo:c.name).includes(query));
  if(field==='game')return games.filter(g=>[g.name,g.id,g.short].some(s=>searchKey(s).includes(query)));
  return services.filter(s=>s.name.includes(query)||s.id.includes(query));
}

export function progressFor(clubId:string,gameId:string,type:ServiceType,applications:Application[],profile?:Player){
  const record=applications.find(a=>(a.clubId||'official')===clubId&&a.serviceType===type&&a.gameIds.includes(gameId));
  const membership=profile?.memberships?.find(m=>m.clubId===clubId&&m.gameId===gameId&&m.serviceType===type);
  const certified=profile?.memberships?!!membership:clubId==='official'&&!!profile&&canServe(profile,type,gameId);
  const available=membership?.available??profile?.available;
  const locked=certified||record?.status==='pending'||record?.status==='assessment'||record?.status==='approved';
  const state=certified?(available?'已入驻 · 可接单':'已入驻 · 禁止接单'):
    record?{pending:'资料审核中',assessment:'考核进行中',approved:'入驻已暂停',rejected:'未通过 · 可重新申请'}[record.status]:'';
  return {state,locked,certified,score:record?.score,note:record?.reviewNote};
}

export function progressItems(clubs:ClubOption[],games:Game[],applications:Application[],profile?:Player,selectedClubId?:string){
  const clubNames=new Map<string,string>();
  for(const c of clubs)clubNames.set(c.id,c.name);
  for(const m of profile?.memberships??[]){
    if(!clubNames.has(m.clubId))clubNames.set(m.clubId,m.clubName||m.clubId);
  }
  for(const a of applications){
    const id=a.clubId||'official';
    if(!clubNames.has(id))clubNames.set(id,a.clubName||(id==='official'?'官方俱乐部':id));
  }
  if(!profile?.memberships&&profile?.qualifications?.length&&!clubNames.has('official')){
    clubNames.set('official','官方俱乐部');
  }
  const clubIds=selectedClubId?[selectedClubId]:Array.from(clubNames.keys());
  return clubIds.flatMap(clubId=>{
    const clubName=clubNames.get(clubId)||clubId;
    return games.flatMap(g=>services.map(s=>{
      const status=progressFor(clubId,g.id,s.id,applications,profile);
      return {
        id:`${clubId}-${g.id}-${s.id}`,
        clubId,
        clubName,
        label:selectedClubId?`${g.name} · ${s.name}`:`${clubName} · ${g.name} · ${s.name}`,
        ...status,
      };
    }));
  }).filter(item=>item.state);
}
