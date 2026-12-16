import { certifiedInClub, isClubProduct, qualifiedGames, type EscortProfile, type Product, type ServiceType } from '@stellar/core';

export function escortProducts(profile: EscortProfile, products: Product[], gameId: string, type: ServiceType) {
  const games = qualifiedGames(profile, type);
  return products.filter(product => product.active && isClubProduct(product) && product.serviceType === type
    && certifiedInClub(profile, product.clubId, type, product.gameId) && games.includes(product.gameId) && (gameId === 'all' || product.gameId === gameId));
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
