package cn.normanclub.wallet;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;
import static cn.normanclub.common.ApiException.require;

/** ISO weekdays 1–7, with Monday in the least significant bit. */
public record WithdrawalPolicy(int withdrawalDaysMask, int freezeDays) {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    public WithdrawalPolicy {
        require(withdrawalDaysMask >= 1 && withdrawalDaysMask <= 127, 400, "请至少选择一个提现开放日");
        require(freezeDays >= 0 && freezeDays <= 30, 400, "资金冻结期须为 0 至 30 天");
    }

    public static WithdrawalPolicy fromDays(List<?> days, int freezeDays) {
        require(days != null && !days.isEmpty() && days.size() <= 7, 400, "请选择 1 至 7 个提现开放日");
        int mask = 0;
        for (Object value : days) {
            require(value instanceof Integer || value instanceof Long, 400, "提现开放日须为整数");
            long day = ((Number) value).longValue();
            require(day >= 1 && day <= 7, 400, "提现开放日须为周一至周日");
            int bit = 1 << ((int) day - 1);
            require((mask & bit) == 0, 400, "提现开放日不能重复");
            mask |= bit;
        }
        return new WithdrawalPolicy(mask, freezeDays);
    }

    private boolean includes(int day) {
        return (withdrawalDaysMask & (1 << (day - 1))) != 0;
    }

    public List<Integer> withdrawalDays() {
        return IntStream.rangeClosed(1, 7).filter(this::includes).boxed().toList();
    }

    public boolean openAt(long epochMillis) {
        return includes(Instant.ofEpochMilli(epochMillis).atZone(BEIJING).getDayOfWeek().getValue());
    }
}
