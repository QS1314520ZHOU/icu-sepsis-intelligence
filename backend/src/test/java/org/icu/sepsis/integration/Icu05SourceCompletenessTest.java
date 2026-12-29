package org.icu.sepsis.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCursor;
import java.util.*;
import org.bson.Document;
import org.icu.sepsis.sepsis.Icu05Rules.Evidence;
import org.junit.jupiter.api.Test;

class Icu05SourceCompletenessTest {
  @SuppressWarnings("unchecked")
  private FindIterable<Document> query(int size, MongoCursor<Document> cursor) {
    FindIterable<Document> query = mock(FindIterable.class);
    Iterator<Document> values = java.util.stream.IntStream.range(0,size)
        .mapToObj(i->new Document("value",i)).iterator();
    when(query.limit(3)).thenReturn(query); when(query.iterator()).thenReturn(cursor);
    when(cursor.hasNext()).thenAnswer(inv->values.hasNext());
    when(cursor.next()).thenAnswer(inv->values.next()); return query;
  }
  @Test @SuppressWarnings("unchecked") void exactLimitIsCompleteAndCursorClosed() {
    Evidence e = new Evidence(); MongoCursor<Document> cursor = mock(MongoCursor.class);
    assertEquals(2,Icu05SourceReader.bounded(query(2,cursor),2,e,"bedside").size());
    assertTrue(e.failed.isEmpty()); assertTrue(e.truncatedSources.isEmpty()); verify(cursor).close();
  }
  @Test @SuppressWarnings("unchecked") void extraRecordMarksSourceIncompleteAndClosesCursor() {
    Evidence e = new Evidence(); MongoCursor<Document> cursor = mock(MongoCursor.class);
    assertEquals(2,Icu05SourceReader.bounded(query(3,cursor),2,e,"bedside").size());
    assertEquals(Set.of("bedside"),e.failed); assertEquals(Set.of("bedside"),e.truncatedSources); verify(cursor).close();
  }
  @Test @SuppressWarnings("unchecked") void cursorIsClosedWhenSourceThrows() {
    Evidence e = new Evidence(); MongoCursor<Document> cursor = mock(MongoCursor.class);
    FindIterable<Document> query = query(1,cursor);
    when(cursor.hasNext()).thenThrow(new IllegalStateException("synthetic read failure"));
    assertThrows(IllegalStateException.class,()->Icu05SourceReader.bounded(query,2,e,"bedside")); verify(cursor).close();
  }

  @Test void lactateUnitMustBeExplicitAndSupported() {
    assertTrue(Icu05SourceReader.confirmedLactateUnit(" mmol/L "));
    for(String unit:List.of("", "mg/dL", "mmol", "unknown")) assertFalse(Icu05SourceReader.confirmedLactateUnit(unit));
    assertFalse(Icu05SourceReader.confirmedLactateUnit(null));
  }

  @Test void fluidIntakeParsingFollowsFieldAudit() {
    java.util.Date t = java.util.Date.from(java.time.Instant.parse("2026-12-20T03:00:00Z"));
    // fVal preferred over strVal; valid must be boolean true.
    var iv = Icu05SourceReader.parseFluidIntake(new Document("code", "param_YaoYeti_in_hour")
        .append("time", t).append("fVal", 250.5).append("strVal", "999").append("valid", true));
    assertEquals(org.icu.sepsis.sepsis.Icu05Rules.FluidIntake.IV, iv.kind);
    assertEquals(250.5, iv.ml);
    // strVal fallback when fVal absent.
    var blood = Icu05SourceReader.parseFluidIntake(new Document("code", "param_YaoShuXue_in_hour")
        .append("time", t).append("strVal", "300").append("valid", true));
    assertEquals(org.icu.sepsis.sepsis.Icu05Rules.FluidIntake.BLOOD, blood.kind);
    assertEquals(300.0, blood.ml);
    var enteral = Icu05SourceReader.parseFluidIntake(new Document("code", "param_YaoStomach_in_hour")
        .append("time", t).append("fVal", 0).append("strVal", "50").append("valid", true));
    assertEquals(org.icu.sepsis.sepsis.Icu05Rules.FluidIntake.ENTERAL, enteral.kind);
    assertEquals(0.0, enteral.ml, "fVal 0 is a recorded zero, not missing");
    // valid=false / non-boolean / unknown code / missing time are not intake records.
    assertNull(Icu05SourceReader.parseFluidIntake(new Document("code", "param_YaoYeti_in_hour")
        .append("time", t).append("fVal", 100).append("valid", false)));
    assertNull(Icu05SourceReader.parseFluidIntake(new Document("code", "param_YaoYeti_in_hour")
        .append("time", t).append("fVal", 100).append("valid", "valid")));
    assertNull(Icu05SourceReader.parseFluidIntake(new Document("code", "param_niaoLiang")
        .append("time", t).append("fVal", 100).append("valid", true)));
    assertNull(Icu05SourceReader.parseFluidIntake(new Document("code", "param_YaoYeti_in_hour")
        .append("fVal", 100).append("valid", true)));
    // Bucket without any value stays a record with null ml (incomplete, not zero).
    var noValue = Icu05SourceReader.parseFluidIntake(new Document("code", "param_YaoYeti_in_hour")
        .append("time", t).append("valid", true));
    assertNotNull(noValue);
    assertNull(noValue.ml);
  }

  @Test void patientWeightParsing() {
    assertEquals(65.0, Icu05SourceReader.weightKg("65"));
    assertEquals(65.5, Icu05SourceReader.weightKg(" 65.5 "));
    assertEquals(20.0, Icu05SourceReader.weightKg("20"));
    assertEquals(250.0, Icu05SourceReader.weightKg(250));
    for (Object bad : new Object[] {null, "", "abc", "0", "19.9", "250.1", "1800"})
      assertNull(Icu05SourceReader.weightKg(bad), "weight " + bad + " not adopted");
  }
}
