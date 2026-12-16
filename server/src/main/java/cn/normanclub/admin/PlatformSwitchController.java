package cn.normanclub.admin;

import cn.normanclub.business.PlatformSwitchService;
import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/admin/switches")
public class PlatformSwitchController {
    private final PlatformSwitchService switches;
    public PlatformSwitchController(PlatformSwitchService switches) { this.switches = switches; }

    @GetMapping ApiResponse<?> read(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
        return ApiResponse.ok(switches.read(actor), request);
    }

    @PatchMapping ApiResponse<?> change(@AuthenticationPrincipal Actor actor,
            @RequestBody Map<String,Object> body, HttpServletRequest request) {
        return ApiResponse.ok(switches.change(actor, body), request);
    }
}
