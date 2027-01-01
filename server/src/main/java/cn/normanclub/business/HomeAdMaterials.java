package cn.normanclub.business;

import java.util.*;
import org.springframework.stereotype.Component;
import cn.normanclub.business.HomeAdStore.*;
import cn.normanclub.common.*;
import cn.normanclub.security.Crypto;

/** Promote the existing public card. A replacement cover or revised copy must not inherit an earlier approval. */
@Component
public class HomeAdMaterials {
    public record Choice(String id,String title,String detail,String version) {}
    private final HomeAdStore db;
    private final CatalogMapper catalog;
    public HomeAdMaterials(HomeAdStore db,CatalogMapper catalog){this.db=db;this.catalog=catalog;}

    private static boolean allowed(Card c) {
        return ServiceText.allowed(c.title)&&ServiceText.allowed(c.description)&&ServiceText.allowed(c.playCategory);
    }
    static String version(Card c) {
        // Include the image version and price, but not changing counters (sales, members, favourites).
        var content=Arrays.asList(c.id,c.clubId,c.clubName,c.title,c.description,c.playCategory,c.gameId,
                c.serviceType,c.coverKey,Integer.toString(c.price));
        return Crypto.sha256(String.join("\u0000",content));
    }
    Card find(String kind,String club,String id) {
        return db.cards(kind,club,id).stream().filter(HomeAdMaterials::allowed).findFirst().orElse(null);
    }
    boolean matches(Booking b) {
        var current=find(b.kind,b.clubId,b.targetId);
        return current!=null&&b.materialHash.equals(version(current));
    }
    private Choice choice(Card c,Map<String,String> games) {
        if(c.gameId==null)return new Choice(c.id,c.title,"ID "+c.clubNo,version(c));
        String detail=games.getOrDefault(c.gameId,c.gameId)+" · "+c.playCategory+" · "+
                ("hourly".equals(c.serviceType)?"娱乐":"技术")+" · ¥"+java.math.BigDecimal.valueOf(c.price,2);
        String title="official".equals(c.clubId)?ClubBrand.catalogTitle(c.title):c.title;
        return new Choice(c.id,title,detail,version(c));
    }
    private Map<String,String> games(){
        var names=new HashMap<String,String>();
        for(var g:catalog.platformGames())names.put(g.id,g.name);
        return names;
    }
    List<Choice> choices(String kind,String club) {
        var names=games();
        return db.cards(kind,club,null).stream().filter(HomeAdMaterials::allowed).map(c->choice(c,names)).toList();
    }
    void snapshot(Card c,Booking b) {
        var choice=choice(c,games());
        b.clubName=c.clubName;b.clubNo=c.clubNo;b.targetId=c.id;b.title=choice.title();
        b.itemDetail=choice.detail();b.coverKey=c.coverKey;b.materialHash=choice.version();
    }
}
