package cn.normanclub.admin;

import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.AbuseService;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static cn.normanclub.common.ApiException.require;

@RestController
@RequestMapping("/v1/auth/staff/club-applications")
public class ClubApplicationController {
    private final ClubService service;
    private final AbuseService abuse;

    public ClubApplicationController(ClubService service, AbuseService abuse) {
        this.service=service;
        this.abuse=abuse;
    }

    private String guest(Actor actor, HttpServletRequest request) {
        // The security filter checks the origin allowlist and supplies the verified client address.
        require(actor==null && "staff".equals(request.getHeader("X-Session-Audience"))
                && "h5".equals(request.getHeader("X-Client-Type")) && request.getHeader("Origin")!=null,
                403,"请从俱乐部管理后台登录页申请入驻");
        return (String)request.getAttribute("verifiedClientIp");
    }

    @PostMapping
    ApiResponse<?> create(@AuthenticationPrincipal Actor actor, @RequestBody Map<String,Object> body,
                          HttpServletRequest request) {
        abuse.limit("club-apply-ip",guest(actor,request),5,600_000);
        return ApiResponse.ok(service.register(body),request);
    }

    @PostMapping("/status")
    ApiResponse<?> status(@AuthenticationPrincipal Actor actor, @RequestBody Map<String,Object> body,
                          HttpServletRequest request) {
        abuse.limit("club-progress-ip",guest(actor,request),30,60_000);
        return ApiResponse.ok(service.progress(body),request);
    }
}
