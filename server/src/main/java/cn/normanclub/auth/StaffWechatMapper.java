package cn.normanclub.auth;

import org.apache.ibatis.annotations.*;

@Mapper
interface StaffWechatMapper {
    class Flow {
        public String ticketHash, desktopHash, siteOrigin, workspace, deviceLabel, staffId, sessionHash;
        public String bindingId, subjectHash, phase;
        public long expiresAt;
        boolean binding() { return sessionHash != null; }
    }

    @Insert("""
        INSERT INTO staff_wechat_request
          (ticket_hash,desktop_hash,site_origin,workspace,device_label,staff_id,session_hash,binding_id,phase,expires_at)
        VALUES (#{ticketHash},#{desktopHash},#{siteOrigin},#{workspace},#{deviceLabel},#{staffId},#{sessionHash},#{bindingId},'pending',#{expiresAt})
        """)
    void create(Flow f);

    @Update("""
        UPDATE staff_wechat_request SET state_hash=#{state}, phone_hash=#{phone}
        WHERE ticket_hash=#{ticket} AND phase='pending' AND site_origin=#{site} AND expires_at>#{now}
        """)
    int authorize(String site, String ticket, String state, String phone, long now);

    // Consume state before the remote call. No database transaction spans the WeChat exchange.
    @Update("""
        UPDATE staff_wechat_request SET state_hash=NULL
        WHERE state_hash=#{state} AND phone_hash=#{phone} AND site_origin=#{site} AND phase='pending' AND expires_at>#{now}
        """)
    int consumeState(String site, String state, String phone, long now);

    @Select("""
        SELECT * FROM staff_wechat_request WHERE phone_hash=#{phone} AND site_origin=#{site}
          AND state_hash IS NULL AND phase=#{phase} AND expires_at>#{now} FOR UPDATE
        """)
    Flow phone(String site, String phone, String phase, long now);

    @Update("""
        UPDATE staff_wechat_request SET phase='scanned', phone_hash=#{proof}, staff_id=#{staff}, binding_id=#{binding}, subject_hash=#{subject}
        WHERE ticket_hash=#{ticket}
        """)
    void scanned(String ticket, String proof, String staff, String binding, String subject);

    @Update("""
        UPDATE staff_wechat_request SET phase=#{phase}, pairing_hash=#{pairing}, phone_hash=NULL, state_hash=NULL
        WHERE ticket_hash=#{ticket}
        """)
    void decide(String ticket, String phase, String pairing);

    @Select("""
        SELECT * FROM staff_wechat_request WHERE ticket_hash=#{ticket} AND desktop_hash=#{desktop}
          AND site_origin=#{site} AND expires_at>#{now} FOR UPDATE
        """)
    Flow desktop(String site, String ticket, String desktop, long now);

    @Delete("DELETE FROM staff_wechat_request WHERE ticket_hash=#{ticket} AND expires_at>#{now}")
    int consume(String ticket, long now);

    @Delete("DELETE FROM staff_wechat_request WHERE ticket_hash=#{ticket} AND pairing_hash=#{pairing} AND expires_at>#{now}")
    int pair(String ticket, String pairing, long now);

    @Select("SELECT id FROM staff_account WHERE wechat_subject_hash=#{subject}")
    String owner(String subject);

    @Update("UPDATE staff_account SET wechat_subject_hash=#{subject},wechat_binding_id=#{binding} WHERE id=#{staff}")
    void change(String staff, String subject, String binding);

    @Delete("DELETE FROM auth_session WHERE audience='staff' AND account_id=#{staff} AND token_hash<>#{keep}")
    void revokeOthers(String staff, String keep);
}
