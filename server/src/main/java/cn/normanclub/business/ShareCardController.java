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
public class ShareCardController {
    private final ShareCardService cards;
    public ShareCardController(ShareCardService cards) { this.cards = cards; }

    @GetMapping("/catalog/share")
    ApiResponse<?> card(HttpServletRequest request) {
        return ApiResponse.ok(cards.card(), request);
    }

    @GetMapping(value="/catalog/share/cover", produces=MediaType.IMAGE_JPEG_VALUE)
    byte[] cover(@RequestParam(defaultValue="0") String v) {
        return cards.cover(Integer.parseInt(v));
    }

    @GetMapping("/admin/share")
    ApiResponse<?> settings(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
        return ApiResponse.ok(cards.settings(actor), request);
    }

    @PatchMapping("/admin/share")
    ApiResponse<?> change(@AuthenticationPrincipal Actor actor, @RequestBody Map<String,Object> body,
            HttpServletRequest request) {
        return ApiResponse.ok(cards.change(actor, body), request);
    }
}
