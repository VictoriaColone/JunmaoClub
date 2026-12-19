package db.migration;

import java.sql.Connection;
import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Enable the ordinary operating controls and a locked platform rate for every club. */
public class V42__Self_operated_club_settlement extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override
    public void migrate(Context context) throws Exception {
        Connection db = context.getConnection();
        boolean mysql = "MySQL".equals(db.getMetaData().getDatabaseProductName());
        try (var sql = db.createStatement()) {
            dropCheck(db,mysql,"operating_club","ck_official_open");
            if (!hasConstraint(db,mysql,"operating_club","ck_official_state")) {
                sql.execute("ALTER TABLE operating_club ADD CONSTRAINT ck_official_state CHECK (id<>'official' OR status IN ('active','paused'))");
            }
            dropCheck(db,mysql,"operating_club","ck_official_self_operated");
            dropCheck(db,mysql,"club_order","ck_official_order_self_operated");

            // The official club's agreed initial rate is zero. Other clubs retain their
            // negotiated rates; new partner clubs receive a rate during approval.
            sql.executeUpdate("UPDATE operating_club SET platform_bps=0 WHERE id='official' AND platform_bps IS NULL");
            // Before V42 the self-operated designation left the platform rate blank on orders.
            // Initialize only those missing snapshots, preserving every recorded rate.
            sql.executeUpdate("UPDATE club_order SET platform_bps=0 WHERE self_operated=TRUE AND platform_bps IS NULL");
        }
    }

    private static void dropCheck(Connection db,boolean mysql,String table,String constraint) throws SQLException {
        if (hasConstraint(db,mysql,table,constraint)) {
            try(var sql=db.createStatement()) {
                sql.execute("ALTER TABLE "+table+(mysql?" DROP CHECK ":" DROP CONSTRAINT ")+constraint);
            }
        }
    }

    private static boolean hasConstraint(Connection db,boolean mysql,String table,String constraint) throws SQLException {
        try(var query=db.prepareStatement("""
            SELECT COUNT(*) FROM information_schema.table_constraints
            WHERE table_schema=? AND LOWER(table_name)=? AND LOWER(constraint_name)=?
            """)) {
            query.setString(1,mysql?db.getCatalog():db.getSchema());
            query.setString(2,table);
            query.setString(3,constraint);
            try(var rows=query.executeQuery()) {return rows.next()&&rows.getInt(1)>0;}
        }
    }
}
