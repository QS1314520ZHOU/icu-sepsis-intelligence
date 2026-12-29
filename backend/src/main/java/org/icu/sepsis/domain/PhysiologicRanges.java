package org.icu.sepsis.domain;

/**
 * Artifact gate for bedside vitals: values outside these bounds are treated as
 * sensor/line-flush artifacts (e.g. SBP=0 with valid=true, found in the 2026 Q3
 * real-data validation, docs/65 section 9), never as clinical triggers.
 *
 * <p>These are plausibility bounds, not clinical thresholds. They mirror the
 * ranges already enforced by {@link ClinicalRules#valid} so the organ panel,
 * screening and data-quality views agree on what counts as a usable value.
 * Unknown codes return true (other gates decide); known codes must be inside.
 */
public final class PhysiologicRanges {
  private PhysiologicRanges() {}

  public static boolean plausible(String code, Double value) {
    if (code == null || value == null || !Double.isFinite(value)) return false;
    double v = value;
    switch (code) {
      case "HR": return v >= 10 && v <= 300;
      case "RR": return v >= 0 && v <= 100;
      case "TEMP": return v >= 30 && v <= 45;
      // SpO2 below 10% is incompatible with a perfused sensor reading; 0 is artifact.
      case "SPO2": return v >= 10 && v <= 100;
      case "MAP": case "SBP": case "DBP":
      case "MAP_IBP": case "MAP_NIBP": case "SBP_IBP": case "SBP_NIBP":
      case "DBP_IBP": case "DBP_NIBP":
        return v >= 10 && v <= 300;
      case "LACTATE": return v >= 0 && v <= 40;
      case "GCS": return v >= 3 && v <= 15 && v == Math.rint(v);
      case "RASS": return v >= -5 && v <= 4 && v == Math.rint(v);
      case "FIO2": return v >= 21 && v <= 100;
      case "PF_RATIO": return v > 0 && v <= 1000;
      case "CREA": return v > 0 && v <= 3000;
      case "PLT": return v >= 0 && v <= 3000;
      case "TBIL": return v >= 0 && v <= 2000;
      case "URINE_OUTPUT": return v >= 0 && v <= 5000;
      // Hourly nursing intake buckets (ml in one hour): negative or implausibly large
      // values are recording artifacts, gated out of Bundle fluid accumulation.
      // IV allows rapid-infusion rates; blood/enteral hourly volumes are smaller.
      case "IV_INTAKE_HOURLY": return v >= 0 && v <= 10000;
      case "BLOOD_INTAKE_HOURLY": case "ENTERAL_INTAKE_HOURLY": return v >= 0 && v <= 5000;
      case "WEIGHT": return v > 0 && v <= 500;
      default: return true;
    }
  }
}
