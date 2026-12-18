package cn.normanclub.business;

import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1")
public class ClubBannerController {
    private final ClubBannerService banners;
    public ClubBannerController(ClubBannerService banners){this.banners=banners;}

    @GetMapping("/catalog/clubs/{club}/banners")
    ApiResponse<?> list(@PathVariable String club,HttpServletRequest r){
        return ApiResponse.ok(banners.visible(club),r);
    }
    @GetMapping(value="/catalog/clubs/{club}/banners/{id}/{part}",produces=MediaType.IMAGE_JPEG_VALUE)
    byte[] image(@PathVariable String club,@PathVariable String id,@PathVariable String part){
        return banners.image(club,id,part);
    }
    @GetMapping("/admin/club-banners")
    ApiResponse<?> settings(@AuthenticationPrincipal Actor actor,HttpServletRequest r){
        return ApiResponse.ok(banners.settings(actor),r);
    }
    @PostMapping("/admin/club-banners")
    ApiResponse<?> save(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ApiResponse.ok(banners.save(actor,body),r);
    }
    @DeleteMapping("/admin/club-banners/{id}")
    ApiResponse<?> remove(@AuthenticationPrincipal Actor actor,@PathVariable String id,HttpServletRequest r){
        return ApiResponse.ok(banners.remove(actor,id),r);
    }
}
