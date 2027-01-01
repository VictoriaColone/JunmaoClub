import {CLUB_NAME} from './brand';
import type {CatalogClub,ClubOffer,Game,Product,ServiceType} from './types';

// The offline catalog and the fallback for older directory responses use the same price groups.
export function clubsFromProducts(products:Product[]):CatalogClub[]{
  const clubs=new Map<string,CatalogClub & {offers:ClubOffer[]}>();
  for(const product of products){
    if(!product.active||product.sellerType!=='club')continue;
    const id=product.clubId||'official';
    let club=clubs.get(id);
    if(!club){
      club={id,name:product.sellerName,clubNo:product.clubNo||(id==='official'?'000001':''),offers:[]};
      clubs.set(id,club);
    }
    const {gameId,serviceType,price}=product;
    const offer=club.offers.find(o=>o.gameId===gameId&&o.serviceType===serviceType);
    if(offer)offer.minPrice=Math.min(offer.minPrice,price);
    else club.offers.push({gameId,serviceType,minPrice:price});
  }
  return [...clubs.values()];
}

// Demo equivalents of the official catalog installed by Flyway V3. Prices are in fen.
export const clubProductId=(type:ServiceType,game:string)=>`club-${type}-${game}`;
export function createClubProducts():Product[]{
  return ['delta','valorant','lol'].flatMap(gameId=>(['hourly','escort'] as const).map(serviceType=>({
    id:clubProductId(serviceType,gameId),userId:null,playerId:null,sellerType:'club' as const,clubId:'official',clubNo:'000001',sellerName:'君茂电竞',
    gameId,serviceType,title:CLUB_NAME+' · '+(serviceType==='hourly'?'时长组队':'任务护航'),
    description:'俱乐部官方服务，付款后由通过对应游戏与类型考核的成员抢单。',
    playCategory:serviceType==='hourly'?'时长组队':'任务护航',
    price:serviceType==='hourly'?6800:12800,task:'',active:true,createdAt:0,
  })));
}

export function catalogProducts(products:Product[], games:Game[], gameId:string, serviceType:ServiceType|null,
                                search:string, scope:string[]|null) {
  const term=search.trim().toLowerCase();
  const gameNames=new Map(games.map(game=>[game.id,game.name]));
  return products.filter(product=>product.active && (!serviceType||product.serviceType===serviceType)
    && (gameId==='all'||gameId===product.gameId)
    && (!scope||scope.includes(product.clubId||'official'))
    && (!term||[product.title,product.playCategory,product.sellerName,product.clubNo,gameNames.get(product.gameId),product.description]
      .join(' ').toLowerCase().includes(term)));
}
