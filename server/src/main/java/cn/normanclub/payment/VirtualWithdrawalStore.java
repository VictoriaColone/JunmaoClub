package cn.normanclub.payment;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Each write commits before contacting WeChat. A restart can only resume queries. */
@Repository
class VirtualWithdrawalStore {
    private final JdbcTemplate db;

    VirtualWithdrawalStore(DataSource source) {
        db = new JdbcTemplate(source);
    }

    record Order(String number, long amountFen, String reference, long nextCheckAt) {}

    boolean alreadyRecorded(String appId, String offerId, LocalDate day) {
        return db.queryForObject("""
            SELECT COUNT(*) FROM wechat_virtual_withdrawal
            WHERE app_id=? AND offer_id=? AND business_day=?
            """, Integer.class, appId, offerId, Date.valueOf(day)) > 0;
    }

    boolean reserve(String appId, String offerId, LocalDate day, String number, long amount, long now) {
        try {
            db.update("""
                INSERT INTO wechat_virtual_withdrawal
                (app_id,offer_id,business_day,withdraw_no,amount_fen,state,created_at,updated_at,next_check_at)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, appId, offerId, Date.valueOf(day), number, amount, amount == 0 ? "empty" : "submitted",
                now, now, amount == 0 ? null : now + 60_000);
            return true;
        } catch (DuplicateKeyException alreadyReserved) {
            return false;
        }
    }

    void accepted(String number, String reference, long now) {
        db.update("""
            UPDATE wechat_virtual_withdrawal SET wx_withdraw_no=?,state='processing',updated_at=?
            WHERE withdraw_no=? AND state='submitted' AND wx_withdraw_no IS NULL
            """, reference, now, number);
    }

    List<Order> due(String appId, String offerId, long now) {
        return db.query("""
            SELECT withdraw_no,amount_fen,wx_withdraw_no,next_check_at FROM wechat_virtual_withdrawal
            WHERE app_id=? AND offer_id=? AND next_check_at<=? AND state IN ('submitted','processing')
            ORDER BY next_check_at LIMIT 5
            """, (rs,i) -> new Order(rs.getString(1),rs.getLong(2),rs.getString(3),rs.getLong(4)), appId,offerId,now);
    }

    boolean claim(Order order, long next) {
        return db.update("""
            UPDATE wechat_virtual_withdrawal SET next_check_at=?
            WHERE withdraw_no=? AND next_check_at=? AND state IN ('submitted','processing')
            """, next, order.number(), order.nextCheckAt()) == 1;
    }

    boolean confirm(Order order, long lease, String reference, String state, long now) {
        return db.update("""
            UPDATE wechat_virtual_withdrawal SET state=?, wx_withdraw_no=?, updated_at=?, next_check_at=?
            WHERE withdraw_no=? AND next_check_at=? AND state IN ('submitted','processing')
              AND (wx_withdraw_no IS NULL OR wx_withdraw_no=?)
            """, state,reference,now,"processing".equals(state) ? lease : null,order.number(),lease,reference) == 1;
    }
}
