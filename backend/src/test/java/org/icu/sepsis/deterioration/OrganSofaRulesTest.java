package org.icu.sepsis.deterioration;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.icu.sepsis.domain.Domain.*;

class OrganSofaRulesTest {
  Instant now = Instant.parse("2026-12-25T08:00:00Z");

  Observation obs(String code, double value, String unit, int minutesAgo) {
    var o = new Observation();
    o.patientId = "p"; o.encounterId = "stay"; o.department = "ICU";
    o.parameterCode = code; o.value = value; o.unit = unit;
    o.eventTime = now.minus(Duration.ofMinutes(minutesAgo));
    o.qualityStatus = "valid";
    return o;
  }

  Observation text(String code, String text, int minutesAgo) {
    var o = obs(code, 0, "route", minutesAgo);
    o.value = null; o.text = text;
    return o;
  }

  Map<String, Map<String, Object>> eval(List<Observation> rows) {
    return OrganSofaRules.evaluate(rows, now, Map.of("status", "unknown"),
        Map.of("status", "unknown", "windows", List.of()));
  }

  String status(Map<String, Map<String, Object>> r, String organ) {
    return String.valueOf(r.get(organ).get("status"));
  }

  @Test void spo2AloneNeverGreenAndHypoxemiaLights() {
    assertEquals("unknown", status(eval(List.of(obs("SPO2", 98, "%", 10))), "respiratory"));
    assertEquals("review_required", status(eval(List.of(obs("SPO2", 70, "%", 10))), "respiratory"));
    assertEquals("unknown", status(eval(List.of(obs("RR", 16, "/min", 10))), "respiratory"));
  }

  @Test void sfPairGateAndSpo2Over97NotExtrapolated() {
    var ok = eval(List.of(obs("SPO2", 96, "%", 10), obs("FIO2", 30, "%", 12), obs("RR", 16, "/min", 10)));
    assertEquals("no_observed_trigger", status(ok, "respiratory"));
    var bad = eval(List.of(obs("SPO2", 88, "%", 10), obs("FIO2", 60, "%", 12)));
    assertEquals("review_required", status(bad, "respiratory"));
    var unreliable = eval(List.of(obs("SPO2", 99, "%", 10), obs("FIO2", 80, "%", 12)));
    assertEquals("unknown", status(unreliable, "respiratory"));
  }

  @Test void ventilatorLightsAndShortVentExceptionAndHomeVent() {
    var vent = eval(List.of(text("OXYGEN_ROUTE", "管辅", 30), obs("PF_RATIO", 350, "mmHg", 60)));
    assertEquals("review_required", status(vent, "respiratory"));
    assertEquals("有创呼吸支持中", vent.get("respiratory").get("supportLabel"));
    // Route started 2h ago (records at -120 and -30), oxygenation normal -> labelled, not orange.
    var shortVent = eval(List.of(text("OXYGEN_ROUTE", "管辅", 120), text("OXYGEN_ROUTE", "管辅", 30),
        obs("PF_RATIO", 350, "mmHg", 60)));
    assertEquals("unknown", status(shortVent, "respiratory"));
    var home = eval(List.of(text("OXYGEN_ROUTE", "家用呼吸机", 30),
        obs("SPO2", 96, "%", 10), obs("FIO2", 30, "%", 12)));
    assertEquals("no_observed_trigger", status(home, "respiratory"));
    // Stopped support decays: latest route none supersedes older invasive.
    var stopped = eval(List.of(text("OXYGEN_ROUTE", "管辅", 300), text("OXYGEN_ROUTE", "鼻导管", 20),
        obs("SPO2", 96, "%", 10), obs("FIO2", 30, "%", 12)));
    assertEquals("no_observed_trigger", status(stopped, "respiratory"));
  }

  @Test void vasopressorAndEcmoAndIabpLightCirculatory() {
    var vaso = eval(List.of(obs("VASOPRESSOR_ACTIVE", 1, "boolean", 30),
        obs("MAP", 75, "mmHg", 10), obs("LACTATE", 1.2, "mmol/L", 30)));
    assertEquals("review_required", status(vaso, "circulatory"));
    assertEquals(2, vaso.get("circulatory").get("sofaScore"));
    var dose = eval(List.of(obs("VASOPRESSOR_DOSE", 0.2, "ug/kg/min", 30)));
    assertEquals(4, dose.get("circulatory").get("sofaScore"));
    assertEquals("review_required", status(eval(List.of(obs("ECMO_VA_ACTIVE", 1, "boolean", 30))), "circulatory"));
    assertEquals("review_required", status(eval(List.of(obs("ECMO_VV_ACTIVE", 1, "boolean", 30))), "respiratory"));
    var unknownMode = eval(List.of(obs("ECMO_ACTIVE", 1, "boolean", 30)));
    assertEquals("review_required", status(unknownMode, "respiratory"));
    assertEquals("review_required", status(unknownMode, "circulatory"));
    assertEquals("review_required", status(eval(List.of(obs("IABP_ACTIVE", 1, "boolean", 30))), "circulatory"));
  }

  @Test void circulatoryGreenNeedsBpAndPerfusion() {
    assertEquals("unknown", status(eval(List.of(obs("HR", 80, "bpm", 10))), "circulatory"));
    assertEquals("unknown", status(eval(List.of(obs("MAP", 80, "mmHg", 10))), "circulatory"));
    var green = eval(List.of(obs("MAP", 80, "mmHg", 10), obs("LACTATE", 1.0, "mmol/L", 60)));
    assertEquals("no_observed_trigger", status(green, "circulatory"));
    assertEquals(0, green.get("circulatory").get("sofaScore"));
  }

  @Test void labsEndPermanentGreyWithSofaBands() {
    var green = eval(List.of(obs("PLT", 180, "10^9/L", 120), obs("TBIL", 12, "μmol/L", 120),
        obs("CREA", 80, "μmol/L", 120)));
    assertEquals("no_observed_trigger", status(green, "coagulation"));
    assertEquals("no_observed_trigger", status(green, "hepatic"));
    assertEquals("no_observed_trigger", status(green, "renal"));
    var orange = eval(List.of(obs("PLT", 80, "10^9/L", 120), obs("TBIL", 60, "μmol/L", 120),
        obs("CREA", 250, "μmol/L", 120)));
    assertEquals("review_required", status(orange, "coagulation"));
    assertEquals(2, orange.get("coagulation").get("sofaScore"));
    assertEquals("review_required", status(orange, "hepatic"));
    assertEquals("review_required", status(orange, "renal"));
    // Stale labs (>24h) do not score or green.
    var stale = eval(List.of(obs("PLT", 180, "10^9/L", 60 * 30)));
    assertEquals("unknown", status(stale, "coagulation"));
    assertNull(stale.get("coagulation").get("sofaScore"));
  }

  @Test void rrtLightsRenalChronicDialysisDoesNot() {
    var rrt = eval(List.of(obs("RRT_ACTIVE", 1, "boolean", 60), obs("CREA", 90, "μmol/L", 120)));
    assertEquals("review_required", status(rrt, "renal"));
    assertEquals("RRT中·指征待核对", rrt.get("renal").get("supportLabel"));
    var chronic = eval(List.of(obs("RRT_ACTIVE", 1, "boolean", 60),
        obs("CHRONIC_DIALYSIS", 1, "boolean", 60), obs("CREA", 90, "μmol/L", 120)));
    assertEquals("no_observed_trigger", status(chronic, "renal"));
    assertEquals("维持透析背景", chronic.get("renal").get("supportLabel"));
  }

  @Test void sedationGcsNotAssessableAndPreSedationValue() {
    var sedated = eval(List.of(obs("RASS", -4, "score", 30), obs("GCS", 8, "score", 20)));
    assertEquals("unknown", status(sedated, "neurologic"));
    assertNull(sedated.get("neurologic").get("sofaScore"));
    var pre = eval(List.of(obs("GCS", 15, "score", 300), obs("RASS", -4, "score", 30),
        obs("GCS", 8, "score", 20)));
    assertEquals(0, pre.get("neurologic").get("sofaScore"));
    assertEquals("unknown", status(pre, "neurologic"));
    var awake = eval(List.of(obs("GCS", 15, "score", 300)));
    assertEquals("no_observed_trigger", status(awake, "neurologic"));
  }

  @Test void sofaSummaryIncompleteNeverZeroFilled() {
    var partial = OrganSofaRules.sofaSummary(eval(List.of(obs("PLT", 180, "10^9/L", 60))));
    assertEquals(false, partial.get("complete"));
    assertNull(partial.get("total"));
    assertNull(partial.get("deltaFromAssumedBaseline"));
    var full = eval(List.of(
        obs("PF_RATIO", 450, "mmHg", 60), obs("MAP", 80, "mmHg", 10),
        obs("LACTATE", 1.0, "mmol/L", 60), obs("CREA", 80, "μmol/L", 60),
        obs("PLT", 180, "10^9/L", 60), obs("TBIL", 12, "μmol/L", 60),
        obs("GCS", 15, "score", 60)));
    var summary = OrganSofaRules.sofaSummary(full);
    assertEquals(true, summary.get("complete"));
    assertEquals(0, summary.get("total"));
    assertTrue(String.valueOf(summary.get("baselineAssumption")).contains("基线假定0"));
  }

  @Test void akiHistoricalCandidateDecays() {
    var p = new Patient(); p.id = "p"; p.encounterId = "stay"; p.department = "ICU";
    java.util.function.BiFunction<Double, Integer, Observation> cr = (v, h) -> {
      var o = obs("CREA", v, "μmol/L", h * 60); return o;
    };
    // Trigger at -130h, recovered values since, latest fresh -> history visible, not active.
    var recovered = DeteriorationService.aki(
        List.of(cr.apply(80.0, 160), cr.apply(150.0, 130), cr.apply(100.0, 100), cr.apply(100.0, 1)), now, true);
    assertEquals(true, recovered.get("historicalCandidate"));
    assertEquals(false, recovered.get("historicalActive"));
    // Recent trigger still active.
    var recent = DeteriorationService.aki(
        List.of(cr.apply(80.0, 30), cr.apply(150.0, 2), cr.apply(140.0, 1)), now, true);
    assertEquals(true, recent.get("historicalActive"));
  }

  @Test void artifactValuesNeverTrigger() {
    // SBP=0 line-flush artifact (Q3 validation) must not light circulatory.
    var artifact = eval(List.of(obs("SBP_NIBP", 0, "mmHg", 10),
        obs("MAP_NIBP", 80, "mmHg", 10), obs("LACTATE", 1.0, "mmol/L", 30)));
    assertEquals("no_observed_trigger", status(artifact, "circulatory"));
    assertEquals("unknown", status(eval(List.of(obs("SBP_NIBP", 0, "mmHg", 10))), "circulatory"));
    assertEquals("unknown", status(eval(List.of(obs("SPO2", 0, "%", 10))), "respiratory"));
  }

  @Test void devicePresenceBlocksGreenButDoesNotLightOrange() {
    var renal = eval(List.of(obs("RRT_PRESENT", 1, "boolean", 60), obs("CREA", 90, "μmol/L", 120)));
    assertEquals("unknown", status(renal, "renal"));
    assertEquals("透析装置在位·治疗状态待核", renal.get("renal").get("supportLabel"));
    var resp = eval(List.of(obs("ECMO_PRESENT", 1, "boolean", 60),
        obs("SPO2", 96, "%", 10), obs("FIO2", 30, "%", 12)));
    assertEquals("unknown", status(resp, "respiratory"));
    var circ = eval(List.of(obs("IABP_PRESENT", 1, "boolean", 60),
        obs("MAP", 80, "mmHg", 10), obs("LACTATE", 1.0, "mmol/L", 30)));
    assertEquals("unknown", status(circ, "circulatory"));
  }

  @Test void treatmentTextStateWordsDoNotLight() {
    var paused = eval(List.of(text("TREATMENT", "暂停 CRRT 治疗", 60),
        obs("CREA", 90, "μmol/L", 120)));
    assertEquals("no_observed_trigger", status(paused, "renal"));
    var running = eval(List.of(text("TREATMENT", "开始行血液净化治疗，模式 CVVH", 60),
        obs("CREA", 90, "μmol/L", 120)));
    assertEquals("review_required", status(running, "renal"));
    var ecmoPaused = eval(List.of(text("TREATMENT", "ECMO 暂停，待评估", 60),
        obs("SPO2", 96, "%", 10), obs("FIO2", 30, "%", 12)));
    assertEquals("no_observed_trigger", status(ecmoPaused, "respiratory"));
  }
}
