package cn.normanclub.business;

import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/account/social")
public class SocialController {
    private final SocialService social;
    public SocialController(SocialService social){this.social=social;}

    @GetMapping
    ApiResponse<?> summary(@AuthenticationPrincipal Actor actor,HttpServletRequest r){
        return ApiResponse.ok(social.summary(actor),r);
    }
    @GetMapping("/{kind}")
    ApiResponse<?> list(@AuthenticationPrincipal Actor actor,@PathVariable String kind,
                        @RequestParam(required=false) String cursor,HttpServletRequest r){
        return ApiResponse.ok(social.list(actor,kind,cursor),r);
    }
    @PostMapping
    ApiResponse<?> set(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ApiResponse.ok(social.set(actor,body),r);
    }
}
