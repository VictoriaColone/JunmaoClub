package cn.normanclub.business;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class ProductCardMigrationTest {
    @Test void updateExistingCatalogWithoutChangingPricesOrPublication() throws Exception {
        String url="jdbc:h2:mem:cards_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        try(var db=DriverManager.getConnection(url,"sa","");var s=db.createStatement()){
            var source=new SingleConnectionDataSource(db,true);
            Flyway.configure().dataSource(source).target("51").load().migrate();
            s.executeUpdate("UPDATE product SET price=3700,active=FALSE WHERE service_type='hourly'");
            var migration=Flyway.configure().dataSource(source).target("52").load();
            assertEquals(1,migration.migrate().migrationsExecuted);
            assertEquals(0,migration.migrate().migrationsExecuted);
            boolean hourly=false,escort=false;
            try(var rows=s.executeQuery("SELECT service_type,play_category,price,active,cover_key FROM product")){
                while(rows.next()){
                    assertNull(rows.getString("cover_key"));
                    if("hourly".equals(rows.getString("service_type"))){
                        hourly=true;
                        assertEquals("时长组队",rows.getString("play_category"));
                        assertFalse(rows.getBoolean("active"));
                        assertEquals(3700,rows.getInt("price"));
                    }else{
                        escort=true;
                        assertEquals("任务护航",rows.getString("play_category"));
                    }
                }
            }
            assertTrue(hourly&&escort);
        }
    }
}
