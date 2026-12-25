package org.icu.sepsis.domain;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.icu.sepsis.domain.Domain.Observation;

class LabAttributionRulesTest {
  Instant admitted = Instant.parse("2026-07-01T00:00:00Z");
  Instant asOf = Instant.parse("2026-07-03T00:00:00Z");

  Observation lab(String code, double value, String unit) {
    var o = new Observation();
    o.patientId = "p"; o.encounterId = "stay"; o.department = "ICU";
    o.parameterCode = code; o.value = value; o.unit = unit;
    o.eventTime = asOf.minus(Duration.ofHours(2));
    o.reportedAt = o.eventTime;
    o.sourceRecordId = "lab-1";
    o.clinicalUse = "context_only"; o.encounterLinkStatus = "unconfirmed";
    o.qualityStatus = "unverified";
    return o;
  }

  List<String> reasons(Observation o) {
    return LabAttributionRules.doubtfulReasons(o, "p", "stay", "ICU", admitted, asOf);
  }

  @Test void cleanLabsAutoAttributed() {
    assertTrue(reasons(lab("CREA", 250, "μmol/L")).isEmpty());
    assertTrue(reasons(lab("PLT", 80, "10^9/L")).isEmpty());
    assertTrue(reasons(lab("TBIL", 60, "umol/L")).isEmpty());
    var o = lab("CREA", 90, "μmol/L");
    LabAttributionRules.markAutoAttributed(o);
    assertEquals("source_auto_attributed", o.encounterLinkStatus);
    assertEquals("review", o.clinicalUse);
    assertTrue(o.qualityNote.contains("来源自动归属"));
  }

  @Test void doubtfulLabsStayInManualQueue() {
    // Unrecognized unit (unconverted mmol/L creatinine must not score as umol/L).
    assertFalse(reasons(lab("CREA", 0.25, "mmol/L")).isEmpty());
    // Implausible value.
    assertFalse(reasons(lab("CREA", 9000, "μmol/L")).isEmpty());
    assertFalse(reasons(lab("PLT", -1, "10^9/L")).isEmpty());
    // Report before admission / after asOf.
    var early = lab("TBIL", 12, "μmol/L");
    early.reportedAt = admitted.minus(Duration.ofHours(1)); early.eventTime = early.reportedAt;
    assertTrue(reasons(early).stream().anyMatch(r -> r.contains("入科")));
    var future = lab("TBIL", 12, "μmol/L");
    future.reportedAt = asOf.plus(Duration.ofHours(1)); future.eventTime = future.reportedAt;
    assertFalse(reasons(future).isEmpty());
    // Cancelled result and scope mismatch.
    var cancelled = lab("PLT", 180, "10^9/L");
    cancelled.sourceResultStatus = "已作废";
    assertFalse(reasons(cancelled).isEmpty());
    var other = lab("PLT", 180, "10^9/L");
    other.patientId = "someone-else";
    assertFalse(reasons(other).isEmpty());
    var noId = lab("PLT", 180, "10^9/L");
    noId.sourceRecordId = " ";
    assertFalse(reasons(noId).isEmpty());
  }
}
