package cn.normanclub.admin;

import cn.normanclub.business.HomeRankingService;
import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/admin/home-ranking/{kind}")
public class HomeRankingController {
    private final HomeRankingService rankings;
    public HomeRankingController(HomeRankingService rankings){this.rankings=rankings;}

    @GetMapping
    ApiResponse<?> read(@AuthenticationPrincipal Actor actor,@PathVariable String kind,HttpServletRequest request){
        return ApiResponse.ok(rankings.read(actor,kind),request);
    }
    @GetMapping("/options")
    ApiResponse<?> options(@AuthenticationPrincipal Actor actor,@PathVariable String kind,
                           @RequestParam(required=false)String query,HttpServletRequest request){
        return ApiResponse.ok(rankings.search(actor,kind,query),request);
    }
    @PatchMapping
    ApiResponse<?> save(@AuthenticationPrincipal Actor actor,@PathVariable String kind,
                        @RequestBody Map<String,Object> body,HttpServletRequest request){
        return ApiResponse.ok(rankings.save(actor,kind,body),request);
    }
}
