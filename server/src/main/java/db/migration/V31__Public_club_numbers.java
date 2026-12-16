package db.migration;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Public six-digit numbers never replace relational keys or change existing order ownership. */
public class V31__Public_club_numbers extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws Exception {
        var db=context.getConnection();
        record Club(String id,String nameKey){}
        var rows=new ArrayList<Club>();
        var keys=new HashSet<String>();
        try(var sql=db.createStatement();var results=sql.executeQuery("""
                SELECT id,reserved_name FROM operating_club
                ORDER BY CASE WHEN id='official' THEN 0 ELSE 1 END,created_at,id
                """)){
            while(results.next()){
                String name=results.getString(2);
                String key=name==null?null:Normalizer.normalize(name,Normalizer.Form.NFKC).strip()
                        .replaceAll("\\p{Zs}+"," ").toLowerCase(Locale.ROOT);
                if(key!=null && (key.length()>60||!keys.add(key)))throw new IllegalStateException("Review conflicting club names before V31");
                rows.add(new Club(results.getString(1),key));
            }
        }
        if(rows.isEmpty()||!"official".equals(rows.getFirst().id())||rows.size()>999990)
            throw new IllegalStateException("Invalid club number range or missing official club");
        try(var sql=db.createStatement()){
            sql.execute("ALTER TABLE operating_club ADD COLUMN club_no CHAR(6)");
            try(var update=db.prepareStatement("UPDATE operating_club SET club_no=?,reserved_name=? WHERE id=?")){
                int number=1;
                for(var club:rows){
                    if(number%111111==0)number++;
                    update.setString(1,String.format(Locale.ROOT,"%06d",number++));update.setString(2,club.nameKey());update.setString(3,club.id());
                    update.addBatch();
                }
                update.executeBatch();
            }
            sql.execute("ALTER TABLE operating_club MODIFY COLUMN club_no CHAR(6) NOT NULL");
            sql.execute("ALTER TABLE operating_club ADD CONSTRAINT uq_club_no UNIQUE(club_no)");
            sql.execute("""
                ALTER TABLE operating_club ADD CONSTRAINT ck_club_no CHECK (
                    club_no REGEXP '^[0-9]{6}$' AND
                    ((id='official' AND club_no='000001') OR (id<>'official' AND club_no>'000001')))
                """);
        }
    }
}
