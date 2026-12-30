package org.icu.sepsis.quality;
import static org.junit.jupiter.api.Assertions.*;import java.util.*;import org.junit.jupiter.api.Test;
class QualityReportTest {
 @Test void reportCannotIncludePatientRowsOrConvertUnknownToFailure(){Map<String,Object> board=new HashMap<>();board.put("cases",List.of(Map.of("label","PRIVATE PATIENT")));board.put("windows",List.of(Map.of("key","1h","met",0,"notMet",0,"unknown",3,"inProgress",1)));String text=QualityReportController.render(board).get("text").toString();assertFalse(text.contains("PRIVATE PATIENT"));assertTrue(text.contains("达标率 无法判定"));assertTrue(text.contains("无法判定 3"));assertTrue(text.contains("T0 前 2h 至 T0 后 1h"));assertTrue(text.contains("完成情况未知进分母、不进分子"));assertTrue(text.contains("待复核不进分母"));assertFalse(text.contains("查得清"));assertFalse(text.contains("完成情况未知不进分母"));}
}
