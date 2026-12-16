package cn.normanclub.admin;

import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/admin/clubs")
public class ClubAdminController {
    private final ClubService service;
    public ClubAdminController(ClubService service){this.service=service;}
    @GetMapping ApiResponse<?> list(@AuthenticationPrincipal Actor actor,HttpServletRequest request){
        return ApiResponse.ok(service.list(actor),request);
    }
    @PatchMapping("/{id}") ApiResponse<?> change(@AuthenticationPrincipal Actor actor,@PathVariable String id,
            @RequestBody Map<String,Object> body,HttpServletRequest request){
        service.change(actor,id,body);
        return ApiResponse.ok(null,request);
    }
}
