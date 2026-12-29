package org.icu.sepsis.sepsis;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.icu.sepsis.sepsis.Icu05Rules.*;
import org.junit.jupiter.api.Test;

/**
 * Bundle fluid amount from hourly nursing IV intake buckets (field audit 67):
 * bedside param_YaoYeti_in_hour is the amount source, drugExe nominal volume is
 * detail only and never summed with intake, transfusion/enteral are reference.
 * Synthetic fixtures only.
 */
class Icu05FluidIntakeTest {
  // T0 on the hour so bucket-label boundaries are exact.
  static final Instant T0 = Instant.parse("2026-12-20T02:00:00Z");
  static Instant at(int minutes) { return T0.plus(Duration.ofMinutes(minutes)); }

  static Evidence base() {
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
    vaso.sourceId = "vaso-1";
    vaso.items.add(new DrugItem("去甲肾上腺素注射液", 50.0));
    vaso.actions.add(new Action(at(35), "start"));
    e.drugs.add(vaso);
    e.fluidIntakeAvailable = true;
    Icu05Rules.applyK1Window(e);
    return e;
  }

  static void iv(Evidence e, int minutes, Double ml) {
    e.fluidIntake.add(new FluidIntake(at(minutes), FluidIntake.IV, ml, "iv-" + minutes));
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> c3(Evidence e, String window) {
    Map<String, Object> r = Icu05Rules.evaluate(e);
    Map<String, Object> w = ((List<Map<String, Object>>) r.get("windows")).stream()
        .filter(x -> window.equals(x.get("key"))).findFirst().orElseThrow();
    return ((List<Map<String, Object>>) w.get("items")).stream()
        .filter(i -> "C3".equals(i.get("code"))).findFirst().orElseThrow();
  }

  static Drug fluidDrug(int minutes, String name, Double nominalMl) {
    Drug d = new Drug();
    d.start = at(minutes);
    d.sourceId = "drug-" + minutes + name;
    DrugItem item = new DrugItem(name, nominalMl);
    item.actualInfusedMl = null; // production drugExe: nominal only
    d.items.add(item);
    return d;
  }

  @Test void intakeAccumulatesToTargetWithoutDrugNominal() {
    Evidence e = base();
    iv(e, 60, 800.0); iv(e, 120, 700.0); iv(e, 180, 200.0);
    e.drugs.add(fluidDrug(30, "0.9%氯化钠注射液", 500.0));
    Map<String, Object> c = c3(e, "3h");
    assertEquals(true, c.get("value"));
    assertEquals(1700.0, c.get("actualInfusedMlKnown"), "intake sum only; drug nominal not added");
    assertEquals(3, c.get("fluidRecordCount"));
    assertEquals(true, c.get("amountComplete"),
        "drug items without actual amount must not drag amountComplete to false");
    assertEquals(1500.0, c.get("fluidTargetMl"));
    assertTrue(String.valueOf(c.get("detail")).contains("已累计 1700 ml / 目标 1500 ml"));
    assertTrue(String.valueOf(c.get("detail")).contains("护理出入量静脉入量（含泵入药物液体）"));
    assertEquals(1, c.get("drugFluidRecordCount"));
  }

  @Test void bucketBoundariesT0ExcludedWindowEndIncluded() {
    Evidence e = base();
    iv(e, 0, 5000.0);      // label at T0: hour ending at/before T0, excluded
    iv(e, 60, 500.0);
    iv(e, 180, 1000.0);    // label at 3h window end: included
    iv(e, 240, 5000.0);    // after 3h window
    Map<String, Object> c = c3(e, "3h");
    assertEquals(1500.0, c.get("actualInfusedMlKnown"));
    assertEquals(true, c.get("value"));
    assertEquals(2, c.get("fluidRecordCount"));
    // 1h window: bucket at T0+1h included, T0 bucket excluded.
    assertEquals(500.0, c3(e, "1h").get("actualInfusedMlKnown"));
    assertEquals(true, c3(e, "1h").get("value"));
  }

  @Test void duplicateBucketsCountOnceConflictingDuplicatesIncomplete() {
    Evidence e = base();
    iv(e, 60, 800.0); iv(e, 60, 800.0); iv(e, 120, 700.0);
    Map<String, Object> c = c3(e, "3h");
    assertEquals(1500.0, c.get("actualInfusedMlKnown"), "same (kind,time) bucket counted once");
    assertEquals(2, c.get("fluidRecordCount"));

    Evidence conflict = base();
    iv(conflict, 60, 800.0); iv(conflict, 60, 300.0); iv(conflict, 120, 700.0);
    Map<String, Object> cc = c3(conflict, "3h");
    assertNull(cc.get("value"), "conflicting duplicate bucket cannot be silently picked");
    assertEquals("FLUID_AMOUNT_INCOMPLETE", cc.get("reason"));
    assertEquals(false, cc.get("amountComplete"));
    assertEquals(1, cc.get("gatedRecordCount"));
  }

  @Test void gatedAndMissingBucketsExcludedAndMarked() {
    Evidence e = base();
    iv(e, 60, -50.0); iv(e, 120, 99999.0); iv(e, 180, null);
    Map<String, Object> c = c3(e, "3h");
    assertNull(c.get("value"));
    assertEquals("FLUID_AMOUNT_INCOMPLETE", c.get("reason"));
    assertNull(c.get("actualInfusedMlKnown"), "no plausible bucket -> known amount null, not 0");
    assertEquals(3, c.get("gatedRecordCount"));
    assertEquals(false, c.get("amountComplete"));

    Evidence partial = base();
    iv(partial, 60, 1600.0); iv(partial, 120, -1.0);
    Map<String, Object> pc = c3(partial, "3h");
    assertEquals(true, pc.get("value"), "known sum above target is met despite a gated bucket");
    assertEquals(1600.0, pc.get("actualInfusedMlKnown"));
    assertTrue(String.valueOf(pc.get("detail")).contains("异常未计入"));
  }

  @Test void bloodAndEnteralAreReferenceOnly() {
    Evidence e = base();
    iv(e, 60, 1000.0);
    e.fluidIntake.add(new FluidIntake(at(60), FluidIntake.BLOOD, 600.0, "blood-1"));
    e.fluidIntake.add(new FluidIntake(at(120), FluidIntake.ENTERAL, 500.0, "ent-1"));
    Map<String, Object> c = c3(e, "3h");
    assertEquals(false, c.get("value"), "blood+enteral must not push IV intake over target");
    assertEquals("FLUID_INSUFFICIENT", c.get("reason"));
    assertEquals(1000.0, c.get("actualInfusedMlKnown"));
    assertEquals(600.0, c.get("bloodMlKnown"));
    assertEquals(500.0, c.get("enteralMlKnown"));
    assertTrue(String.valueOf(c.get("detail")).contains("输血参考 600 ml"));
    assertTrue(String.valueOf(c.get("detail")).contains("不计入补液"));
  }

  @Test void weightTargetAndFallback() {
    Evidence e = base();
    e.weightKg = 60.0;
    iv(e, 60, 1600.0);
    Map<String, Object> c = c3(e, "3h");
    assertEquals(1800.0, c.get("fluidTargetMl"), "30 ml/kg x 60 kg");
    assertEquals(false, c.get("value"), "1600 ml is below the weight-based target");
    assertEquals(60.0, c.get("weightKg"));
    assertTrue(String.valueOf(c.get("fluidTargetBasis")).contains("30 ml/kg"));
    assertTrue(String.valueOf(c.get("label")).contains("1800"));

    Evidence noWeight = base();
    iv(noWeight, 60, 1600.0);
    Map<String, Object> nc = c3(noWeight, "3h");
    assertEquals(1500.0, nc.get("fluidTargetMl"));
    assertEquals(true, nc.get("value"));
    assertTrue(String.valueOf(nc.get("fluidTargetBasis")).contains("无可用体重"));

    for (double implausible : new double[] {5.0, 19.9, 250.1, 400.0}) {
      Evidence w = base();
      w.weightKg = implausible;
      iv(w, 60, 1600.0);
      assertEquals(1500.0, c3(w, "3h").get("fluidTargetMl"),
          "weight " + implausible + " kg outside 20-250 not adopted");
      assertNull(c3(w, "3h").get("weightKg"));
    }
  }

  @Test void noRecordZeroRecordAndDrugOnlyAreDistinct() {
    Evidence none = base();
    Map<String, Object> nc = c3(none, "3h");
    assertEquals(false, nc.get("value"));
    assertEquals("FLUID_MISSING", nc.get("reason"), "intake read, truly no record");
    assertNull(nc.get("actualInfusedMlKnown"));
    assertEquals(0, nc.get("fluidRecordCount"));

    Evidence zero = base();
    iv(zero, 60, 0.0); iv(zero, 120, 0.0);
    Map<String, Object> zc = c3(zero, "3h");
    assertEquals(false, zc.get("value"));
    assertEquals("FLUID_INSUFFICIENT", zc.get("reason"), "recorded 0 is not 'no record'");
    assertEquals(0.0, zc.get("actualInfusedMlKnown"));
    assertEquals(true, zc.get("amountComplete"));
    assertTrue(String.valueOf(zc.get("detail")).contains("已累计 0 ml"));

    Evidence drugOnly = base();
    drugOnly.drugs.add(fluidDrug(30, "乳酸林格注射液", 1000.0));
    Map<String, Object> dc = c3(drugOnly, "3h");
    assertNull(dc.get("value"), "execution record without intake amount is unknown, not missing");
    assertEquals("FLUID_AMOUNT_INCOMPLETE", dc.get("reason"));
    assertTrue(String.valueOf(dc.get("detail")).contains("护理静脉入量未取到"));
    assertEquals(true, c3(drugOnly, "1h").get("value"), "1h start proven by execution record");
  }

  @Test void intakeFailureAndDrugFailureSemantics() {
    Evidence intakeFail = base();
    intakeFail.fluidIntakeAvailable = false;
    intakeFail.failed.add("fluidIntake");
    Map<String, Object> c = c3(intakeFail, "3h");
    assertNull(c.get("value"), "intake read failure cannot prove 'no fluid'");
    assertEquals("SOURCE_ERROR", c.get("reason"));

    Evidence drugFail = base();
    drugFail.failed.add("drugExe");
    iv(drugFail, 60, 1600.0);
    Map<String, Object> dc = c3(drugFail, "3h");
    assertEquals(true, dc.get("value"), "intake amount stands when drug detail source fails");
    assertNull(dc.get("drugFluidRecordCount"));
  }

  @Test void oneHourStartFromIntake() {
    Evidence e = base();
    iv(e, 60, 250.0);
    Map<String, Object> c = c3(e, "1h");
    assertEquals(true, c.get("value"));
    assertEquals(250.0, c.get("actualInfusedMlKnown"));
    assertTrue(String.valueOf(c.get("detail")).contains("护理出入量静脉入量"));

    Evidence zero = base();
    iv(zero, 60, 0.0);
    assertEquals(false, c3(zero, "1h").get("value"), "recorded 0 in 1h is not started");
    assertEquals("FLUID_MISSING", c3(zero, "1h").get("reason"));
  }
}
