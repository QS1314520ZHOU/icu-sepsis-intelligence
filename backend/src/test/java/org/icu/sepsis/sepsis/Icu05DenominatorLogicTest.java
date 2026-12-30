package org.icu.sepsis.sepsis;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.icu.sepsis.sepsis.Icu05Rules.*;
import org.junit.jupiter.api.Test;

/** 2026-12-30 confirmed denominator logic: diagnosis entry tiers + shock signal
 *  (vasopressor, or lactate>=2 with low MAP) + infection (incl. diagnosis basis)
 *  + organ dysfunction + no diagnosis conflict. Pending never enters denominator. */
class Icu05DenominatorLogicTest {
  @SuppressWarnings("unchecked")
  static Map<String, Object> entry(Map<String, Object> r) {
    return (Map<String, Object>) Icu05RulesTest.gate(r).get("diagnosisEntry");
  }
  static Evidence base() { return Icu05RulesTest.full(); } // 肺炎|脓毒症, lac 4.6, MAP 58, vaso on

  @Test void sepsisDiagnosisWithShockSignalIsProbableCandidate() {
    Map<String, Object> r = Icu05Rules.evaluate(base());
    assertEquals("septic_shock", r.get("status"));
    assertEquals("sepsis", entry(r).get("tier"));
    assertEquals("probable", entry(r).get("candidateLevel"));
    assertEquals(true, Icu05RulesTest.gate(r).get("shockSignal"));
  }

  @Test void explicitShockDiagnosisIsHighCandidate() {
    Evidence e = base(); e.diagnosisText = "感染性休克";
    Map<String, Object> r = Icu05Rules.evaluate(e);
    assertEquals("septic_shock", r.get("status"));
    assertEquals("explicit_shock", entry(r).get("tier"));
    assertEquals("high", entry(r).get("candidateLevel"));
  }

  @Test void sepsisDiagnosisWithoutShockSignalDoesNotEnter() {
    Evidence e = base();
    e.lactate.clear(); e.lactate.add(new Point(Icu05RulesTest.at(20), 1.2, null, "l"));
    e.map.clear(); e.map.add(new Point(Icu05RulesTest.at(10), 78, "NIBP", "m"));
    e.drugs.removeIf(d -> d.items.get(0).name.contains("肾上腺素"));
    Map<String, Object> r = Icu05Rules.evaluate(e);
    assertEquals(false, Icu05RulesTest.gate(r).get("shockSignal"));
    assertEquals("not_met", r.get("status"));
    assertEquals("NO_SHOCK_SIGNAL", Icu05RulesTest.gate(r).get("reason"));
  }

  @Test void vasopressorAloneIsShockSignalEvenWithNormalLactate() {
    Evidence e = base();
    e.lactate.clear(); e.lactate.add(new Point(Icu05RulesTest.at(20), 1.2, null, "l"));
    e.map.clear(); e.map.add(new Point(Icu05RulesTest.at(10), 78, "NIBP", "m"));
    Map<String, Object> r = Icu05Rules.evaluate(e);
    assertEquals(true, Icu05RulesTest.gate(r).get("shockSignal"));
    assertEquals("septic_shock", r.get("status"));
  }

  @Test void lactateWithLowMapIsShockSignalWithoutVasopressor() {
    Evidence e = base();
    e.drugs.removeIf(d -> d.items.get(0).name.contains("肾上腺素"));
    Map<String, Object> r = Icu05Rules.evaluate(e); // lac 4.6 + MAP 58
    assertEquals(true, Icu05RulesTest.gate(r).get("shockSignal"));
    assertEquals("septic_shock", r.get("status"));
  }

  @Test void lactateHighButMapNormalAndNoVasopressorIsNotShock() {
    Evidence e = base();
    e.map.clear(); e.map.add(new Point(Icu05RulesTest.at(10), 78, "NIBP", "m"));
    e.drugs.removeIf(d -> d.items.get(0).name.contains("肾上腺素"));
    e.gcs.clear(); e.gcs.add(new Point(Icu05RulesTest.at(5), 10, null, "g")); // organ via GCS
    Map<String, Object> r = Icu05Rules.evaluate(e);
    assertEquals(false, Icu05RulesTest.gate(r).get("shockSignal"));
    assertEquals("not_met", r.get("status"));
  }

  @Test void siteInfectionAloneNeverEntersDenominator() {
    Evidence e = base(); e.diagnosisText = "肺炎";
    Map<String, Object> r = Icu05Rules.evaluate(e); // shock + infection + organ all true
    assertEquals("site_infection", entry(r).get("tier"));
    assertEquals("suspected_review", r.get("status"));
    assertEquals("NO_DIAGNOSIS_ENTRY", Icu05RulesTest.gate(r).get("reason"));
  }

  @Test void negatedOrUncertainDiagnosisIsNotEntry() {
    Evidence e = base(); e.diagnosisText = "排除脓毒症|肺炎";
    assertEquals("suspected_review", Icu05Rules.evaluate(e).get("status"));
    e.diagnosisText = "脓毒症待排|肺炎";
    Map<String, Object> r = Icu05Rules.evaluate(e);
    assertNotEquals("sepsis", entry(r).get("tier"));
    assertEquals("suspected_review", r.get("status"));
  }

  @Test void diagnosisConflictGoesToReview() {
    Evidence e = base(); e.diagnosisText = "感染性休克|排除感染性休克";
    Map<String, Object> r = Icu05Rules.evaluate(e);
    assertEquals(true, entry(r).get("conflict"));
    assertEquals("suspected_review", r.get("status"));
    assertEquals("DIAGNOSIS_CONFLICT", Icu05RulesTest.gate(r).get("reason"));
  }

  @Test void explicitShockWithoutShockSignalStaysOut() {
    Evidence e = base(); e.diagnosisText = "脓毒性休克";
    e.lactate.clear(); e.lactate.add(new Point(Icu05RulesTest.at(20), 1.0, null, "l"));
    e.map.clear(); e.map.add(new Point(Icu05RulesTest.at(10), 80, "NIBP", "m"));
    e.drugs.removeIf(d -> d.items.get(0).name.contains("肾上腺素"));
    e.gcs.clear(); e.gcs.add(new Point(Icu05RulesTest.at(5), 10, null, "g"));
    Map<String, Object> r = Icu05Rules.evaluate(e);
    assertEquals("explicit_shock", entry(r).get("tier"));
    assertEquals("not_met", r.get("status"), "candidate pool entry still needs shock signal for denominator");
  }
}
