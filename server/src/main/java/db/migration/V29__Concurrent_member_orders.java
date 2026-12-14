package db.migration;

import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** A slot describes one active participation. Orders still serialize claims on club_order. */
public class V29__Concurrent_member_orders extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws Exception {
        var db = context.getConnection();
        var meta = db.getMetaData();
        boolean mysql = "MySQL".equals(meta.getDatabaseProductName());
        var keys = new TreeMap<Integer,String>();
        String table = meta.storesUpperCaseIdentifiers() ? "BUSY_SLOT" : "busy_slot";
        try (var rows = meta.getPrimaryKeys(db.getCatalog(), mysql ? null : db.getSchema(), table)) {
            while (rows.next()) keys.put(rows.getInt("KEY_SEQ"),rows.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
        }
        var columns = List.copyOf(keys.values());
        if (columns.equals(List.of("player_id","order_id"))) return;
        if (!columns.equals(List.of("player_id"))) throw new IllegalStateException("Unexpected busy_slot primary key");
        try (var sql = db.createStatement()) {
            if (mysql) {
                sql.execute("ALTER TABLE busy_slot DROP PRIMARY KEY, ADD PRIMARY KEY (player_id,order_id)");
            } else {
                // H2 shares the original PK index with the player foreign key.
                sql.execute("""
                    CREATE TABLE busy_slot_v29 (
                      player_id VARCHAR(48) NOT NULL REFERENCES service_profile(id),
                      order_id VARCHAR(48) NOT NULL REFERENCES club_order(id),
                      PRIMARY KEY (player_id,order_id))
                    """);
                sql.execute("INSERT INTO busy_slot_v29 SELECT player_id,order_id FROM busy_slot");
                sql.execute("DROP TABLE busy_slot");
                sql.execute("ALTER TABLE busy_slot_v29 RENAME TO busy_slot");
            }
        }
    }
}
