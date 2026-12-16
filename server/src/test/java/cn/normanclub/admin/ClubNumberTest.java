package cn.normanclub.admin;

import cn.normanclub.common.ApiException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClubNumberTest {
    @Test void ordinaryRangeExcludesEveryRepeatedDigit(){
        assertEquals("000002",ClubService.nextOrdinaryNumber("000001"));
        assertEquals("010000",ClubService.nextOrdinaryNumber("009999"));
        for(int digit=1;digit<=8;digit++){
            int reserved=digit*111111;
            assertEquals(String.valueOf(reserved+1),ClubService.nextOrdinaryNumber(String.valueOf(reserved-1)));
        }
        assertThrows(ApiException.class,()->ClubService.nextOrdinaryNumber("999998"));
    }
}
