package cn.normanclub.acceptance;

import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import cn.normanclub.business.*;
import cn.normanclub.common.*;
import cn.normanclub.payment.*;
import cn.normanclub.security.Actor;
import static cn.normanclub.common.ApiException.require;

@RestController
public class AcceptanceOrderController {
    private final AcceptanceGuard guard;private final AcceptanceGateway gateway;private final PaymentService payments;private final OrderService orders;
    public AcceptanceOrderController(AcceptanceGuard guard,AcceptanceGateway gateway,PaymentService payments,OrderService orders){this.guard=guard;this.gateway=gateway;this.payments=payments;this.orders=orders;}
    @PostMapping("/v1/acceptance/orders/{id}/pay")
    public ApiResponse<?> pay(@AuthenticationPrincipal Actor actor,@PathVariable String id,HttpServletRequest request){
        guard.check(request);var current=orders.get(actor,id);require(actor.id().equals(current.get("bossId")),403,"只能模拟支付自己下的订单");
        if(!"unpaid".equals(current.get("status")))return ApiResponse.ok(current,request);
        var attempt=payments.create(actor,id,Map.of("channel","acceptance"),"acceptance-pay-"+id);payments.prepare((String)attempt.get("id"));payments.acceptVerified(gateway.verified(payments.payment((String)attempt.get("id"))));
        return ApiResponse.ok(orders.get(actor,id),request);
    }
}
