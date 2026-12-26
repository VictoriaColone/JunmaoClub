package db.migration;

import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** New orders opt in at creation. Existing orders keep the inclusive, historical rate. */
public class V45__Independent_commissions extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws SQLException {
        var db = context.getConnection();
        boolean mysql = "MySQL".equals(db.getMetaData().getDatabaseProductName());
        try (var sql = db.createStatement()) {
            // Never silently lower a contracted rate to make legacy configuration fit.
            try (var rows = sql.executeQuery("""
                SELECT 1 FROM operating_club
                WHERE platform_bps + default_commission_bps > 10000
                """)) {
                if (rows.next()) throw new SQLException("请先核对平台抽佣与俱乐部默认抽佣之和超过 100% 的配置");
            }
            sql.execute("ALTER TABLE club_order ADD COLUMN independent_commission BOOLEAN NOT NULL DEFAULT FALSE");
            sql.execute("""
                ALTER TABLE operating_club ADD CONSTRAINT ck_club_commission_total
                CHECK (platform_bps IS NULL OR platform_bps + default_commission_bps <= 10000)
                """);
            sql.execute("ALTER TABLE operating_club DROP " + (mysql ? "CHECK " : "CONSTRAINT ")
                + "ck_club_platform_default_bps");
        }
    }
}
