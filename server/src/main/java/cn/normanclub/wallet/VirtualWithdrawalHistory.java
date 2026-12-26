package cn.normanclub.wallet;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read-only XPay bank withdrawals. WeChat's order query does not return either account. */
@Repository
class VirtualWithdrawalHistory {
    record Entry(long createdAt, String withdrawNo, String sourceAccount, String destinationAccount,
                 long amount, String status, Long successConfirmedAt) {}
    private record Accounts(String source, String destination) {}
    private final NamedParameterJdbcTemplate db;
    private final Map<String,Accounts> changes = new HashMap<>();

    VirtualWithdrawalHistory(DataSource source, @Value("${club.wechat-virtual.withdraw-accounts:}") String config) {
        db = new NamedParameterJdbcTemplate(source);
        if (config.isBlank()) return;
        for (String change : config.split(",")) {
            String[] fields = change.trim().split(":", -1);
            if (fields.length != 3 || !fields[0].matches("[A-Za-z0-9_-]{1,32}")
                || (!fields[1].isEmpty() && !fields[1].matches("[0-9]{1,15}"))
                || (!fields[2].isEmpty() && !fields[2].matches("[0-9]{2}[*]{8,15}[0-9]{2}"))
                || changes.containsKey(fields[0])) {
                // An invalid change must not carry the previous card forward or block the payment jobs.
                changes.clear();
                LoggerFactory.getLogger(getClass()).warn("虚拟支付提现账户展示配置无效，已隐藏账户信息");
                return;
            }
            changes.put(fields[0], new Accounts(fields[1].isEmpty() ? null : fields[1],fields[2].isEmpty() ? null : fields[2]));
        }
    }

    List<Entry> recent() {
        // Resolve changes outside the 200-row window and only for the same app and offer.
        return db.query("""
            SELECT w.created_at,w.withdraw_no,w.amount_fen,w.state,w.updated_at,
                   (SELECT a.withdraw_no FROM wechat_virtual_withdrawal a
                    WHERE a.withdraw_no IN (:starts) AND a.app_id=w.app_id AND a.offer_id=w.offer_id
                      AND a.business_day<=w.business_day AND a.state<>'empty'
                    ORDER BY a.business_day DESC LIMIT 1) AS account_start
            FROM wechat_virtual_withdrawal w
            WHERE w.state<>'empty' AND w.amount_fen>0
            ORDER BY w.created_at DESC,w.withdraw_no DESC LIMIT 200
            """, Map.of("starts", changes.isEmpty() ? List.of("") : changes.keySet()), (rs,i) -> {
                Accounts accounts = changes.get(rs.getString("account_start"));
                String status = rs.getString("state");
                // The runner stops updating a withdrawal once it confirms a terminal state.
                Long successConfirmedAt = "succeeded".equals(status) ? rs.getLong("updated_at") : null;
                return new Entry(rs.getLong("created_at"),rs.getString("withdraw_no"),
                    accounts == null ? null : accounts.source(),accounts == null ? null : accounts.destination(),
                    rs.getLong("amount_fen"),status,successConfirmedAt);
            });
    }
}
