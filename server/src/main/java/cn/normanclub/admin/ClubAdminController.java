package cn.normanclub.admin;

import cn.normanclub.common.ApiResponse;
import cn.normanclub.security.Actor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/admin")
public class ClubAdminController {
    private final ClubService service;
    public ClubAdminController(ClubService service){this.service=service;}
    @GetMapping("/clubs") ApiResponse<?> list(@AuthenticationPrincipal Actor actor,HttpServletRequest request){
        return ApiResponse.ok(service.list(actor),request);
    }
    @PatchMapping("/clubs/{id}") ApiResponse<?> change(@AuthenticationPrincipal Actor actor,@PathVariable String id,
            @RequestBody Map<String,Object> body,HttpServletRequest request){
        service.change(actor,id,body);
        return ApiResponse.ok(null,request);
    }
    @GetMapping("/clubs/{id}/payout")
    ApiResponse<?> payout(@AuthenticationPrincipal Actor actor,@PathVariable String id,HttpServletRequest request){
        return ApiResponse.ok(service.payout(actor,id),request);
    }
    @PatchMapping("/clubs/{id}/payout")
    ApiResponse<?> updatePayout(@AuthenticationPrincipal Actor actor,@PathVariable String id,
            @RequestBody Map<String,Object> body,HttpServletRequest request){
        service.updatePayout(actor,id,body);
        return ApiResponse.ok(null,request);
    }
    @GetMapping("/club-default-commission")
    ApiResponse<?> defaultCommission(@AuthenticationPrincipal Actor actor,HttpServletRequest request){
        return ApiResponse.ok(service.defaultCommission(actor),request);
    }
    @PatchMapping("/club-default-commission")
    ApiResponse<?> updateDefaultCommission(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,
            HttpServletRequest request){
        return ApiResponse.ok(service.updateDefaultCommission(actor,body),request);
    }
    @GetMapping("/club-withdrawal-settings")
    ApiResponse<?> withdrawalSettings(@AuthenticationPrincipal Actor actor,HttpServletRequest request){
        return ApiResponse.ok(service.withdrawalSettings(actor),request);
    }
    @PatchMapping("/club-withdrawal-settings")
    ApiResponse<?> updateWithdrawalSettings(@AuthenticationPrincipal Actor actor,@RequestBody Map<String,Object> body,
            HttpServletRequest request){
        return ApiResponse.ok(service.updateWithdrawalSettings(actor,body),request);
    }
}
