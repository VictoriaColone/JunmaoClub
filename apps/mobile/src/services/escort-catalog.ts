import { certifiedInClub, isClubProduct, qualifiedGames, type CatalogClub, type ClubOffer, type EscortProfile, type Product, type ServiceType } from '@stellar/core';

// Compare like units only. Prefer the hourly service, then show a per-order price for escorts.
export function memberOffer(profile:EscortProfile,clubs:ReadonlyMap<string,CatalogClub>):ClubOffer|undefined{
  const ids=profile.memberships?new Set(profile.memberships.map(m=>m.clubId)):['official'];
  let best:ClubOffer|undefined;
  for(const id of ids){
    for(const offer of clubs.get(id)?.offers??[]){
      const {gameId,serviceType,minPrice}=offer;
      if(!Number.isSafeInteger(minPrice)||minPrice<=0||!qualifiedGames(profile,serviceType).includes(gameId))continue;
      if(!certifiedInClub(profile,id,serviceType,gameId,profile.available))continue;
      if(!best||(best.serviceType==='escort'&&serviceType==='hourly')||
        (best.serviceType===serviceType&&minPrice<best.minPrice))best=offer;
    }
  }
  return best;
}

// Match the club, service and game on the same qualification. A member may be taking
// orders in another club even when their membership here is paused.
export function scopedMember(member:EscortProfile, clubs:string[]|null, game:string, type?:ServiceType):EscortProfile|null {
  if(!member.memberships&&clubs&&!clubs.includes('official'))return null;
  if(!member.memberships&&type)return member;
  const memberships=member.memberships?.filter(m=>(!clubs||clubs.includes(m.clubId))&&(!type||m.serviceType===type)
    &&(game==='all'||m.gameId===game));
  const qualificationGames:NonNullable<EscortProfile['qualificationGames']>={};
  const qualifications=member.qualifications.filter(direction=>{
    if(type&&type!==direction)return false;
    const games=qualifiedGames(member,direction).filter(id=>(game==='all'||game===id)
      &&(!memberships||memberships.some(m=>m.gameId===id&&m.serviceType===direction)));
    if(!games.length)return false;
    qualificationGames[direction]=games;
    return true;
  });
  if(!qualifications.length)return null;
  const gameIds=[...new Set(Object.values(qualificationGames).flat())];
  return {...member,memberships,available:memberships?.some(m=>m.available)??member.available,gameIds,qualifications,qualificationGames};
}

export function escortProducts(profile: EscortProfile, products: Product[], gameId: string, type: ServiceType) {
  const games = qualifiedGames(profile, type);
  return products.filter(product => product.active && isClubProduct(product) && product.serviceType === type
    && certifiedInClub(profile, product.clubId, type, product.gameId) && games.includes(product.gameId) && (gameId === 'all' || product.gameId === gameId));
}

// Referrals are tied to a club, not to a particular game or to taking orders.
export function canReferMember(profile: EscortProfile, product: Product) {
  const club = product.clubId || 'official';
  return product.active && isClubProduct(product) &&
    !!profile.memberships?.some(entry => entry.clubId === club);
}

export function canRecruitMember(profile: EscortProfile, product: Product, ownPlayerId?: string) {
  return profile.available && profile.id !== ownPlayerId && product.active && isClubProduct(product)
    && certifiedInClub(profile, product.clubId, product.serviceType,product.gameId,true)
    && qualifiedGames(profile, product.serviceType).includes(product.gameId);
}

export function escortStatus(profile: EscortProfile) {
  if (!profile.available) return '暂停接单';
  return '接单中';
}

export function memberClubs(member:EscortProfile,gameId:string,type:ServiceType){
  if(!member.memberships)return ['君茂电竞'];
  const matches=member.memberships.filter(q=>q.serviceType===type&&(gameId==='all'||q.gameId===gameId));
  const clubs=new Map<string,{name:string;available:boolean}>();
  for(const q of matches){
    const existing=clubs.get(q.clubId);
    clubs.set(q.clubId,{name:q.clubName,available:q.available||!!existing?.available});
  }
  return [...clubs.values()].sort((a,b)=>Number(b.available)-Number(a.available))
    .map(c=>c.name+(!c.available&&member.available?'（暂停接单）':''));
}
