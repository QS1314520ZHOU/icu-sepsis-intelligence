package org.icu.sepsis.deterioration;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.icu.sepsis.domain.Domain.*;
import org.junit.jupiter.api.Test;

/**
 * M6: missing SOFA sub-inputs stay partial / not assessable, never zero-filled.
 * NOT RUN in the authoring environment (no JDK/Maven); run with {@code mvn test}.
 */
class OrganSofaPartialTest {
  Instant now = Instant.parse("2026-12-25T08:00:00Z");

  Observation obs(String code, double value, String unit, int minutesAgo) {
    var o = new Observation();
    o.patientId = "p";
    o.encounterId = "stay";
    o.department = "ICU";
    o.parameterCode = code;
    o.value = value;
    o.unit = unit;
    o.eventTime = now.minus(Duration.ofMinutes(minutesAgo));
    o.qualityStatus = "valid";
    return o;
  }

  Observation text(String code, String text, int minutesAgo) {
    var o = obs(code, 0, "route", minutesAgo);
    o.value = null;
    o.text = text;
    return o;
  }

  Map<String, Map<String, Object>> eval(List<Observation> rows) {
    return OrganSofaRules.evaluate(
        rows, now, Map.of("status", "unknown"), Map.of("status", "unknown", "windows", List.of()));
  }

  @SuppressWarnings("unchecked")
  List<String> missing(Map<String, Map<String, Object>> r, String organ) {
    return (List<String>) r.get(organ).get("sofaMissing");
  }

  @Test
  void pfBelow200WithoutSupportInfoIsCappedAndLabelledIncomplete() {
    var r = eval(List.of(obs("PF_RATIO", 150, "mmHg", 60)));
    assertEquals(2, r.get("respiratory").get("sofaScore"));
    assertTrue(missing(r, "respiratory").stream().anyMatch(m -> m.contains("呼吸支持状态")));
  }

  @Test
  void pfBelow200WithConfirmedNoSupportNeedsNoSupportCaveat() {
    var r =
        eval(
            List.of(
                text("OXYGEN_ROUTE", "鼻导管", 30), obs("PF_RATIO", 150, "mmHg", 60)));
    assertEquals(2, r.get("respiratory").get("sofaScore"));
    assertTrue(missing(r, "respiratory").stream().noneMatch(m -> m.contains("呼吸支持状态")));
  }

  @Test
  void pfBelow200WithVentilationScoresThree() {
    var r =
        eval(List.of(text("OXYGEN_ROUTE", "管辅", 30), obs("PF_RATIO", 150, "mmHg", 60)));
    assertEquals(3, r.get("respiratory").get("sofaScore"));
  }

  @Test
  void creatinineAloneLabelsIncompleteUrineWindow() {
    var r = eval(List.of(obs("CREA", 80, "μmol/L", 60)));
    assertEquals(0, r.get("renal").get("sofaScore"));
    assertTrue(missing(r, "renal").stream().anyMatch(m -> m.contains("完整24h尿量窗")));
  }

  @Test
  void vasopressorWithoutDoseIsLowestBandAndLabelled() {
    var r = eval(List.of(obs("VASOPRESSOR_ACTIVE", 1, "boolean", 30)));
    assertEquals(2, r.get("circulatory").get("sofaScore"));
    assertTrue(missing(r, "circulatory").stream().anyMatch(m -> m.contains("升压药剂量")));
  }

  @Test
  void noInputsAtAllIsNotAssessableNeverZero() {
    var r = eval(List.of());
    for (var organ : r.values()) assertNull(organ.get("sofaScore"));
    var summary = OrganSofaRules.sofaSummary(r);
    assertEquals(false, summary.get("complete"));
    assertNull(summary.get("total"));
  }
}
