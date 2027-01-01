package cn.normanclub.admin;

import java.util.*;
import cn.normanclub.business.*;
import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/admin/home-ads/{kind}")
public class HomeAdController {
    private final HomeAdService ads;
    private final CatalogService catalog;
    public HomeAdController(HomeAdService ads,CatalogService catalog){this.ads=ads;this.catalog=catalog;}

    @GetMapping("/slots")
    ApiResponse<?> slots(@AuthenticationPrincipal Actor actor,@PathVariable String kind,HttpServletRequest r){
        return ApiResponse.ok(ads.settings(actor,kind),r);
    }
    @PatchMapping("/slots/{number}")
    ApiResponse<?> configure(@AuthenticationPrincipal Actor actor,@PathVariable String kind,@PathVariable int number,
                             @RequestBody Map<String,Object> body,HttpServletRequest r){
        return ApiResponse.ok(ads.configure(actor,kind,number,body),r);
    }
    @GetMapping("/available")
    ApiResponse<?> available(@AuthenticationPrincipal Actor actor,@PathVariable String kind,
                             @RequestParam(required=false) String targetId,HttpServletRequest r){
        return ApiResponse.ok(ads.available(actor,kind,targetId),r);
    }
    @PostMapping("/checkout")
    ApiResponse<?> checkout(@AuthenticationPrincipal Actor actor,@PathVariable String kind,@RequestBody Map<String,Object> body,
                            HttpServletRequest r){
        // Only select configured notification origins. Do not interpolate a request header into a payment URL.
        String origin=switch(r.getServerName().toLowerCase(Locale.ROOT)){
            case "ops.junmaoclub.cn" -> "https://www.junmaoclub.cn";
            case "ops.junmaoclub.com" -> "https://www.junmaoclub.com";
            default -> "";
        };
        return ApiResponse.ok(ads.checkout(actor,kind,origin,body),r);
    }
    @GetMapping("/mine/{id}")
    ApiResponse<?> payment(@AuthenticationPrincipal Actor actor,@PathVariable String kind,@PathVariable String id,HttpServletRequest r){
        return ApiResponse.ok(ads.payment(actor,kind,id),r);
    }
    @GetMapping("/mine")
    ApiResponse<?> mine(@AuthenticationPrincipal Actor actor,@PathVariable String kind,@RequestParam(required=false) String status,
                        @RequestParam(defaultValue="1") int page,HttpServletRequest r){
        return ApiResponse.ok(ads.history(actor,kind,false,status,page),r);
    }
    @GetMapping("/reviews")
    ApiResponse<?> reviews(@AuthenticationPrincipal Actor actor,@PathVariable String kind,@RequestParam(required=false) String status,
                           @RequestParam(defaultValue="1") int page,HttpServletRequest r){
        return ApiResponse.ok(ads.history(actor,kind,true,status,page),r);
    }
    @GetMapping("/reviews/{id}/cover")
    ApiResponse<?> cover(@AuthenticationPrincipal Actor actor,@PathVariable String kind,@PathVariable String id,HttpServletRequest r){
        var b=ads.preview(actor,kind,id);
        var jpeg=catalog.productCover(null,b.targetId,b.coverKey);
        return ApiResponse.ok("data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(jpeg),r);
    }
    @PostMapping("/reviews/{id}")
    ApiResponse<?> review(@AuthenticationPrincipal Actor actor,@PathVariable String kind,@PathVariable String id,
                          @RequestBody Map<String,Object> body,HttpServletRequest r){
        return ApiResponse.ok(ads.review(actor,kind,id,body),r);
    }
}
