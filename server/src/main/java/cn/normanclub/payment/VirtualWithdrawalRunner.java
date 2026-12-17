package cn.normanclub.payment;

import cn.normanclub.security.Crypto;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Withdraw cleared mini-program XPay funds to the account already configured at WeChat. */
@Component
class VirtualWithdrawalRunner {
    private static final Logger LOG = LoggerFactory.getLogger(VirtualWithdrawalRunner.class);
    private static final String ZONE = "Asia/Shanghai";
    private final WechatVirtualPaymentConfig config;
    private final WechatVirtualSandboxClient client;
    private final VirtualWithdrawalStore store;
    private final Clock clock;

    VirtualWithdrawalRunner(WechatVirtualPaymentConfig config, WechatVirtualSandboxClient client,
                            VirtualWithdrawalStore store, Clock clock) {
        this.config=config;
        this.client=client;
        this.store=store;
        this.clock=clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reportSchedule() {
        if (config.autoWithdrawalEnabled) {
            LOG.info("XPay 自动提现已启用，每天 08:00 ({}) 提取全部可提现余额", ZONE);
        }
    }

    @Scheduled(cron="0 0 8 * * *", zone=ZONE, scheduler="virtualWithdrawalScheduler")
    public void daily() {
        if (!config.autoWithdrawalEnabled) return;
        var now=ZonedDateTime.now(clock.withZone(ZoneId.of(ZONE)));
        if (now.getHour()!=8) return;
        var day=now.toLocalDate();
        if (store.alreadyRecorded(config.appId,config.offerId,day)) return;
        long amount;
        try {
            var response=client.queryBizBalance(config.appId,config.appSecret,config.appKey);
            requireSuccess(response);
            var balance=response.path("balance_available");
            if (!"CNY".equals(balance.path("currency_code").asText(""))) throw new IllegalArgumentException();
            amount=fen(balance.path("amount"));
        } catch (RuntimeException unavailable) {
            LOG.warn("XPay 可提现余额查询或校验失败，未发起提现");
            return;
        }

        String number="JM"+day.format(DateTimeFormatter.BASIC_ISO_DATE)
            +Crypto.sha256(config.appId+":"+config.offerId).substring(0,20);
        if (!store.reserve(config.appId,config.offerId,day,number,amount,clock.millis())) return;
        if (amount==0) {
            LOG.info("XPay 无可提现余额，已跳过，日期 {}", day);
            return;
        }
        // A timeout may follow a successful submission. Never send another create for this day.
        try {
            var result=client.createWithdrawal(config.appId,config.appSecret,config.appKey,number,amount);
            store.accepted(number,reference(result,number),clock.millis());
        } catch (RuntimeException uncertain) {
            LOG.warn("XPay 提现受理结果未知，将按原单号查单，日期 {}", day);
        }
    }

    @Scheduled(cron="30 */5 * * * *", zone=ZONE, scheduler="virtualWithdrawalScheduler")
    public void reconcile() {
        if (!config.autoWithdrawalEnabled) return;
        // Covers a restart or a balance lookup failure in the 08:00 hour.
        daily();
        for (var order:store.due(config.appId,config.offerId,clock.millis())) {
            long lease=clock.millis()+300_000;
            if (!store.claim(order,lease)) continue;
            try {
                var response=client.queryWithdrawal(config.appId,config.appSecret,config.appKey,order.number());
                String wxNumber=reference(response,order.number());
                if ((order.reference()!=null && !order.reference().equals(wxNumber))
                    || fen(response.path("withdraw_amount"))!=order.amountFen()) throw new IllegalArgumentException();
                String state=switch (integer(response.path("status"))) {
                    case 1 -> "processing";
                    case 2 -> "succeeded";
                    case 3 -> "failed";
                    default -> throw new IllegalArgumentException();
                };
                if (!store.confirm(order,lease,wxNumber,state,clock.millis())) continue;
                if ("failed".equals(state)) {
                    LOG.warn("微信虚拟支付提现失败，请核对平台提现记录，单号 {}", order.number());
                } else if ("succeeded".equals(state)) {
                    LOG.info("微信虚拟支付提现成功，单号 {}", order.number());
                }
            } catch (RuntimeException uncertain) {
                // Never log a signed URL, raw channel response or financial account details.
                LOG.warn("XPay 提现查单暂未确认，将继续查询原单，单号 {}",order.number());
            }
        }
    }

    private static int integer(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToInt()) throw new IllegalArgumentException();
        return value.intValue();
    }

    private static void requireSuccess(JsonNode result) {
        if (integer(result.path("errcode"))!=0) throw new IllegalArgumentException();
    }

    private static String reference(JsonNode result, String number) {
        requireSuccess(result);
        var wxNumber=result.path("wx_withdraw_no");
        if (!number.equals(result.path("withdraw_no").asText("")) || !wxNumber.isString()
            || !wxNumber.asText().matches("[a-zA-Z0-9_-]{1,128}")) throw new IllegalArgumentException();
        return wxNumber.asText();
    }

    private static long fen(JsonNode yuan) {
        if (!yuan.isString() || !yuan.asText().matches("[0-9]{1,17}(?:[.][0-9]{1,2})?")) throw new IllegalArgumentException();
        return new BigDecimal(yuan.asText()).movePointRight(2).longValueExact();
    }
}
