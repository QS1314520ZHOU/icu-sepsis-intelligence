package org.icu.sepsis.sepsis;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.icu.sepsis.sepsis.Icu05Rules.*;
import org.junit.jupiter.api.Test;

/**
 * Production-path regressions for K-02b (K1 window) and K-02c (fluid actual volume).
 * Synthetic fixtures only; no production data. NOTE: not yet run on a machine with
 * java/mvn at authoring time -- pending CI / local `mvn test` verification (docs/64).
 */
class Icu05ProductionWindowFluidTest {
  static final Instant T0 = Instant.parse("2026-12-20T02:00:00Z");
  static Instant at(int minutes) { return T0.plus(Duration.ofMinutes(minutes)); }

  /** Minimal evidence as Icu05SourceReader.collect would build it, incl. applyK1Window. */
  static Evidence productionEvidence() {
    Evidence e = new Evidence();
    e.k1Selection = "maximum";
    e.asOf = at(7 * 60);
    e.t0 = T0;
    e.icuAdmission = at(-30);
    e.hospitalAdmission = at(-300);
    e.admissionType = "入院";
    e.diagnosisText = "肺炎|脓毒症";
    e.vasoDictionary.add("去甲肾上腺素注射液");
    e.lactate.add(new Point(at(20), 4.6, null, "lac-1"));
    e.map.add(new Point(at(10), 58, "IBP", "map-1"));
    Drug vaso = new Drug();
    vaso.start = at(35);
    vaso.sourceId = "SmartCare.drugExe:vaso-1";
    vaso.items.add(new DrugItem("去甲肾上腺素注射液", 50.0));
    vaso.actions.add(new Action(at(35), "start"));
    e.drugs.add(vaso);
    Icu05Rules.applyK1Window(e);
    return e;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> gateItem(Map<String, Object> r, String group, String code) {
    Map<String, Object> gate = (Map<String, Object>) r.get("gate");
    return ((List<Map<String, Object>>) gate.get(group)).stream()
        .filter(i -> code.equals(i.get("code"))).findFirst().orElseThrow();
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> windowItem(Map<String, Object> r, String key, String code) {
    Map<String, Object> w = ((List<Map<String, Object>>) r.get("windows")).stream()
        .filter(x -> key.equals(x.get("key"))).findFirst().orElseThrow();
    return ((List<Map<String, Object>>) w.get("items")).stream()
        .filter(i -> code.equals(i.get("code"))).findFirst().orElseThrow();
  }

  static Drug fluidDrug(int minutes, String name, Double nominalMl, Double actualMl, String sourceId) {
    Drug d = new Drug();
    d.start = at(minutes);
    d.sourceId = sourceId;
    DrugItem item = new DrugItem(name, nominalMl);
    item.actualInfusedMl = actualMl;
    d.items.add(item);
    d.actions.add(new Action(at(minutes), "start"));
    return d;
  }

  // ---- K-02b: K1 window definition and production wiring ----

  @Test void applyK1WindowUsesNarrowWindowWithAdmissionFloor() {
    Evidence e = productionEvidence();
    assertEquals(at(-120), e.k1WindowStart);
    assertEquals(at(60), e.k1WindowEnd);
    assertNotNull(e.k1WindowSource);
    assertFalse(e.k1WindowSource.isBlank());

    Evidence admittedLate = productionEvidence();
    admittedLate.hospitalAdmission = at(-45);
    Icu05Rules.applyK1Window(admittedLate);
    assertEquals(at(-45), admittedLate.k1WindowStart, "window must not start before this admission");
    assertEquals(at(60), admittedLate.k1WindowEnd);

    Evidence noT0 = new Evidence();
    Icu05Rules.applyK1Window(noT0);
    assertNull(noT0.k1WindowStart);
    assertNull(noT0.k1WindowEnd);
  }

  @Test void productionEvidenceReachesSepticShockAndPoolEligibility() {
    Map<String, Object> r = Icu05Rules.evaluate(productionEvidence());
    assertEquals("septic_shock", r.get("status"));
    assertEquals(true, gateItem(r, "shock", "K1").get("value"));
    assertEquals(true, gateItem(r, "shock", "K1").get("windowConfirmed"));
    assertEquals(at(-120), gateItem(r, "shock", "K1").get("windowFrom"));
    assertEquals(at(60), gateItem(r, "shock", "K1").get("windowTo"));
    @SuppressWarnings("unchecked") Map<String, Object> pool = (Map<String, Object>) r.get("pool");
    assertEquals(true, pool.get("eligible"), "denominator candidate must be reachable, not structurally zero");
  }

  @Test void k1BoundariesAreInclusiveAndOutsideRecordsIgnored() {
    Evidence e = productionEvidence();
    e.lactate.clear();
    e.lactate.add(new Point(at(-121), 9.0, null, "before-window"));
    e.lactate.add(new Point(at(-120), 2.0, null, "window-start"));
    e.lactate.add(new Point(at(61), 9.0, null, "after-window"));
    Map<String, Object> k1 = Icu05Rules.k1(e);
    assertEquals(true, k1.get("value"), "lactate exactly 2.0 at window start meets K1");
    assertEquals("window-start", k1.get("sourceId"));

    e.lactate.clear();
    e.lactate.add(new Point(at(60), 1.9, null, "window-end"));
    assertEquals(false, Icu05Rules.k1(e).get("value"), "closed window, max below 2 is a true negative");

    e.lactate.clear();
    e.lactate.add(new Point(at(61), 9.0, null, "only-after-window"));
    Map<String, Object> missing = Icu05Rules.k1(e);
    assertNull(missing.get("value"), "no lactate inside window is missing, not negative");
    assertEquals("DATA_MISSING_LAC", missing.get("reason"));
  }

  @Test void k1OpenWindowBelowThresholdOrMissingIsUnknownNotNegative() {
    Evidence e = productionEvidence();
    e.asOf = at(30);
    e.lactate.clear();
    e.lactate.add(new Point(at(10), 1.5, null, "early-low"));
    Map<String, Object> k1 = Icu05Rules.k1(e);
    assertNull(k1.get("value"), "a later in-window record can still raise the maximum");
    assertEquals("K1_WINDOW_OPEN", k1.get("reason"));
    assertEquals(1.5, k1.get("number"), "observed maximum stays traceable while unknown");

    e.lactate.clear();
    assertNull(Icu05Rules.k1(e).get("value"));
    assertEquals("K1_WINDOW_OPEN", Icu05Rules.k1(e).get("reason"));

    e.lactate.add(new Point(at(20), 2.5, null, "early-high"));
    assertEquals(true, Icu05Rules.k1(e).get("value"), ">=2 is final even before window closes");
  }

  @Test void k1MissingAndSourceFailureStayUnknown() {
    Evidence e = productionEvidence();
    e.lactate.clear();
    assertNull(Icu05Rules.k1(e).get("value"));
    e.lactate.add(new Point(at(20), 4.0, null, "lac"));
    e.failed.add("bGATemp");
    Map<String, Object> k1 = Icu05Rules.k1(e);
    assertNull(k1.get("value"));
    assertEquals("SOURCE_ERROR", k1.get("reason"));
  }

  @Test void suspectedOnlyCasesNeverEnterDenominatorStatus() {
    Evidence k2Only = productionEvidence();
    k2Only.lactate.clear();
    k2Only.lactate.add(new Point(at(20), 1.2, null, "low"));
    Map<String, Object> r = Icu05Rules.evaluate(k2Only);
    assertEquals("septic_shock", r.get("status"), "vasopressor alone is a shock signal with sepsis diagnosis entry");
    @SuppressWarnings("unchecked") Map<String, Object> gate = (Map<String, Object>) r.get("gate");
    assertEquals(true, gate.get("suspectedWarning"));

    Evidence k1Only = productionEvidence();
    k1Only.drugs.clear();
    Map<String, Object> r2 = Icu05Rules.evaluate(k1Only);
    assertEquals("septic_shock", r2.get("status"), "lactate>=2 with low MAP is a shock signal without vasopressor");
  }

  @Test void manualOverrideAllowedOnlyWithConfirmedWindow() {
    Map<String, Object> automatic = Icu05Rules.evaluate(productionEvidence());
    automatic.put("available", true);
    Icu05Override override = new Icu05Override();
    override.id = "ov-1";
    override.scope = "judgement";
    override.windowKey = "gate";
    override.targetId = "K1";
    override.manualValue = false;
    override.t0 = T0;
    override.ruleVersion = Icu05Rules.RULE_VERSION;
    override.reasonText = "synthetic review";
    Map<String, Object> reviewed = Icu05ManualRules.evaluate(automatic, List.of(override));
    @SuppressWarnings("unchecked") List<Map<String, Object>> overrides =
        (List<Map<String, Object>>) reviewed.get("overrides");
    assertEquals(true, overrides.get(0).get("applied"),
        "with the production K1 window confirmed, audited manual override is no longer blocked");
    assertEquals(false, gateItem(reviewed, "shock", "K1").get("value"));
    assertEquals(true, gateItem(reviewed, "shock", "K1").get("autoValue"),
        "automatic value is preserved alongside the manual value");
  }

  // ---- MAP / lactate thresholds (documented local divergences) ----

  @Test void mapBoundaryIs65InclusiveNot70() {
    for (double[] c : new double[][] {{64.9, 1}, {65.0, 1}, {65.1, 0}, {69.9, 0}}) {
      Evidence e = productionEvidence();
      e.map.clear();
      e.map.add(new Point(at(10), c[0], "IBP", "map"));
      assertEquals(c[1] == 1, windowItem(Icu05Rules.evaluate(e), "1h", "C1").get("value"),
          "MAP " + c[0]);
    }
    Evidence missing = productionEvidence();
    missing.map.clear();
    assertNull(windowItem(Icu05Rules.evaluate(missing), "1h", "C1").get("value"),
        "missing MAP is unknown, not normal");
  }

  @Test void lactateTriggerBoundaryIs4Inclusive() {
    Evidence e = productionEvidence();
    e.lactate.clear();
    e.lactate.add(new Point(at(20), 4.0, null, "lac"));
    assertEquals(true, windowItem(Icu05Rules.evaluate(e), "1h", "C2").get("value"));
    e.lactate.clear();
    e.lactate.add(new Point(at(20), 3.9, null, "lac"));
    assertEquals(false, windowItem(Icu05Rules.evaluate(e), "1h", "C2").get("value"));
  }

  // ---- K-02c: fluid actual volume tri-state ----

  @Test void fluidActualVolumeReachingTargetIsMet() {
    Evidence e = productionEvidence();
    e.drugs.add(fluidDrug(30, "0.9%氯化钠注射液", 500.0, 500.0, "fluid-1"));
    e.drugs.add(fluidDrug(90, "乳酸林格注射液", 1000.0, 1000.0, "fluid-2"));
    Map<String, Object> c3 = windowItem(Icu05Rules.evaluate(e), "3h", "C3");
    assertEquals(true, c3.get("value"));
    assertEquals(1500.0, c3.get("actualInfusedMlKnown"));
    assertEquals(true, c3.get("amountComplete"));
    assertEquals(2, c3.get("fluidRecordCount"));
  }

  @Test void fluidNominalVolumeWithoutActualIsUnknownNotZero() {
    Evidence e = productionEvidence();
    // Exactly what the production reader produces today: nominal liquidAmount, actual null.
    e.drugs.add(fluidDrug(30, "0.9%氯化钠注射液", 500.0, null, "fluid-1"));
    e.drugs.add(fluidDrug(90, "乳酸林格注射液", 1000.0, null, "fluid-2"));
    Map<String, Object> c3 = windowItem(Icu05Rules.evaluate(e), "3h", "C3");
    assertNull(c3.get("value"), "nominal bag volume must not prove actual infused volume");
    assertEquals("FLUID_AMOUNT_INCOMPLETE", c3.get("reason"));
    assertNull(c3.get("actualInfusedMlKnown"), "missing amount is null, never displayed as 0");
    assertFalse(String.valueOf(c3.get("detail")).contains("累计 0"));
    // 1h only requires fluid started, which the execution record does prove.
    assertEquals(true, windowItem(Icu05Rules.evaluate(e), "1h", "C3").get("value"));
  }

  @Test void fluidPartialActualBelowTargetIsUnknown() {
    Evidence e = productionEvidence();
    e.drugs.add(fluidDrug(30, "0.9%氯化钠注射液", 500.0, 500.0, "fluid-1"));
    e.drugs.add(fluidDrug(90, "乳酸林格注射液", 1000.0, null, "fluid-2"));
    Map<String, Object> c3 = windowItem(Icu05Rules.evaluate(e), "3h", "C3");
    assertNull(c3.get("value"), "known 500ml plus unknown remainder cannot be judged insufficient");
    assertEquals(500.0, c3.get("actualInfusedMlKnown"));
    assertEquals(false, c3.get("amountComplete"));
  }

  @Test void fluidKnownActualAboveTargetIsMetDespiteMissingRemainder() {
    Evidence e = productionEvidence();
    e.drugs.add(fluidDrug(30, "0.9%氯化钠注射液", 500.0, 1600.0, "fluid-1"));
    e.drugs.add(fluidDrug(90, "乳酸林格注射液", 1000.0, null, "fluid-2"));
    assertEquals(true, windowItem(Icu05Rules.evaluate(e), "3h", "C3").get("value"));
  }

  @Test void fluidNoRecordsAndCompleteInsufficientAreDistinctNegatives() {
    Evidence none = productionEvidence();
    Map<String, Object> c3None = windowItem(Icu05Rules.evaluate(none), "3h", "C3");
    assertEquals(false, c3None.get("value"));
    assertEquals("FLUID_MISSING", c3None.get("reason"));
    assertEquals(0, c3None.get("fluidRecordCount"));

    Evidence insufficient = productionEvidence();
    insufficient.drugs.add(fluidDrug(30, "0.9%氯化钠注射液", 500.0, 500.0, "fluid-1"));
    Map<String, Object> c3 = windowItem(Icu05Rules.evaluate(insufficient), "3h", "C3");
    assertEquals(false, c3.get("value"));
    assertEquals("FLUID_INSUFFICIENT", c3.get("reason"));
    assertEquals(true, c3.get("amountComplete"));
  }

  @Test void fluidDuplicateExecutionRecordCountedOnce() {
    Evidence e = productionEvidence();
    e.drugs.add(fluidDrug(30, "乳酸林格注射液", 1000.0, 1000.0, "SmartCare.drugExe:same-id"));
    e.drugs.add(fluidDrug(30, "乳酸林格注射液", 1000.0, 1000.0, "SmartCare.drugExe:same-id"));
    e.drugs.add(fluidDrug(90, "0.9%氯化钠注射液", 500.0, 400.0, "SmartCare.drugExe:other-id"));
    Map<String, Object> c3 = windowItem(Icu05Rules.evaluate(e), "3h", "C3");
    assertEquals(1400.0, c3.get("actualInfusedMlKnown"), "duplicate record must not double-count");
    assertEquals(false, c3.get("value"));
    assertEquals(2, c3.get("fluidRecordCount"));
  }

  @Test void fluidInvalidActualAmountIsIncompleteNotNegative() {
    Evidence e = productionEvidence();
    e.drugs.add(fluidDrug(30, "乳酸林格注射液", 1000.0, Double.NaN, "fluid-nan"));
    Map<String, Object> c3 = windowItem(Icu05Rules.evaluate(e), "3h", "C3");
    assertNull(c3.get("value"));
    assertEquals("FLUID_AMOUNT_INCOMPLETE", c3.get("reason"));
  }

  @Test void fluidSourceFailureIsUnknown() {
    Evidence e = productionEvidence();
    e.failed.add("drugExe");
    Map<String, Object> c3 = windowItem(Icu05Rules.evaluate(e), "3h", "C3");
    assertNull(c3.get("value"));
    assertEquals("SOURCE_ERROR", c3.get("reason"));
  }
}
