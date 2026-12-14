package db.migration;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.text.Normalizer;
import java.util.*;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import cn.normanclub.security.Crypto;

public class V28__Member_enrollment extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws Exception {
        var db = context.getConnection();
        boolean mysql = "MySQL".equals(db.getMetaData().getDatabaseProductName());
        // MySQL commits DDL separately. Allow a partially installed or DBA-prepared schema.
        String[] tables = {"member_enrollment", "member_voice", "club_order"};
        String[] columns = {"nickname_key", "clip", "game_account_enc"};
        try (var stream = getClass().getResourceAsStream("/db/schema/member-enrollment-v28.sql");
             var statement = db.createStatement();
             var probe = db.prepareStatement("SELECT 1 FROM information_schema.columns WHERE table_schema=? "
                    + "AND LOWER(table_name)=? AND LOWER(column_name)=?")) {
            String[] ddl = new String(Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8).split(";");
            for (int i=0; i<tables.length; i++) {
                probe.setString(1, mysql ? db.getCatalog() : db.getSchema());
                probe.setString(2, tables[i]);
                probe.setString(3, columns[i]);
                try (var found = probe.executeQuery()) {
                    if (!found.next()) statement.execute(ddl[i]);
                }
            }
        }
        backfill(db);
    }

    private void backfill(Connection db) throws Exception {
        Set<String> reserved = new HashSet<>();
        try (var stmt = db.createStatement(); var keys = stmt.executeQuery("SELECT nickname_key FROM member_enrollment")) {
            while (keys.next()) reserved.add(keys.getString(1));
        }
        try (var stmt = db.createStatement();
             var rows = stmt.executeQuery("""
                 SELECT p.id,p.name,(SELECT i.subject_cipher FROM login_identity i
                    WHERE i.user_id=p.user_id AND i.provider='phone' AND i.app_id=''
                    ORDER BY i.created_at DESC,i.id LIMIT 1) phone_cipher
                 FROM service_profile p JOIN club_user u ON u.id=p.user_id
                 WHERE u.closed_at IS NULL AND (p.approved=TRUE OR EXISTS
                    (SELECT 1 FROM qualification_application a WHERE a.player_id=p.id))
                    AND NOT EXISTS (SELECT 1 FROM member_enrollment e WHERE e.player_id=p.id)
                 ORDER BY p.approved DESC,p.created_at,p.id
                 """);
             var insert = db.prepareStatement("INSERT INTO member_enrollment(player_id,nickname_key,phone_cipher) VALUES(?,?,?)");
             var rename = db.prepareStatement("UPDATE service_profile SET name=? WHERE id=?")) {
            while (rows.next()) {
                String original = rows.getString("name"), name = original, key;
                int suffix = 1;
                while (!reserved.add(key = Crypto.sha256(Normalizer.normalize(name, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT)))) {
                    String ending = "·" + (++suffix);
                    name = original.substring(0, Math.min(original.length(), 60 - ending.length())) + ending;
                }
                if (!name.equals(original)) {
                    rename.setString(1, name);
                    rename.setString(2, rows.getString("id"));
                    rename.executeUpdate();
                }
                insert.setString(1, rows.getString("id"));
                insert.setString(2, key);
                insert.setString(3, rows.getString("phone_cipher"));
                insert.executeUpdate();
            }
        }
    }
}
