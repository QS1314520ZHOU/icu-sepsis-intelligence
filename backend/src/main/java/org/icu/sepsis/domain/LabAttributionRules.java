package org.icu.sepsis.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.icu.sepsis.domain.Domain.Observation;

/**
 * Source auto-attribution for SOFA labs (CREA/PLT/TBIL), approved 2026-12-25
 * after the Q3 real-data validation showed the manual-review-only gate left
 * renal/coagulation/hepatic permanently grey (0 manual reviews landed).
 *
 * <p>Governance: a lab result linked from the source system by patient key is
 * attributed to this encounter automatically ONLY when every auditable check
 * below passes; the row is labelled {@code source_auto_attributed} (来源自动归属)
 * so it is distinguishable from physician-confirmed evidence, and a physician
 * review can still overturn it. Any failed check keeps the row
 * {@code context_only} in the manual-review queue with the reasons recorded —
 * never silently released, never shown as normal.
 *
 * <p>Checks: scoped patient/encounter/department, recognized unit (after any
 * documented unit conversion by the reader), plausible value range, report
 * time inside [admission, asOf], source record id present, and no cancelled /
 * invalid result status.
 */
public final class LabAttributionRules {
  public static final Set<String> LABS = Set.of("CREA", "PLT", "TBIL");
  public static final String AUTO = "source_auto_attributed";
  public static final String PHYSICIAN = "physician_confirmed";

  private LabAttributionRules() {}

  public static boolean unitRecognized(String code, String unit) {
    if (unit == null) return false;
    if ("PLT".equals(code)) return unit.replace("×", "").trim().equalsIgnoreCase("10^9/L");
    return Set.of("μmol/L", "µmol/L", "umol/L", "micromol/L").contains(unit.trim());
  }

  /** Reasons auto-attribution is refused; empty list means auto-attribution is allowed. */
  public static List<String> doubtfulReasons(Observation o, String patientId, String encounterId,
      String department, Instant admittedAt, Instant asOf) {
    var reasons = new ArrayList<String>();
    if (o == null || !LABS.contains(o.parameterCode)) {
      reasons.add("非SOFA检验项目");
      return reasons;
    }
    if (!java.util.Objects.equals(o.patientId, patientId)
        || !java.util.Objects.equals(o.encounterId, encounterId)
        || !java.util.Objects.equals(o.department, department)) reasons.add("患者/住院/科室关联不一致");
    if (o.sourceRecordId == null || o.sourceRecordId.isBlank()) reasons.add("缺少来源记录标识");
    if (o.value == null || !PhysiologicRanges.plausible(o.parameterCode, o.value))
      reasons.add("数值缺失或超出合理范围");
    if (!unitRecognized(o.parameterCode, o.unit)) reasons.add("单位未识别");
    Instant t = o.reportedAt != null ? o.reportedAt : o.eventTime;
    if (t == null) reasons.add("缺少报告时间");
    else {
      if (asOf != null && t.isAfter(asOf)) reasons.add("报告时间晚于评估时点");
      if (admittedAt != null && t.isBefore(admittedAt)) reasons.add("报告时间早于入科时间");
      if (admittedAt == null) reasons.add("入科时间未确认");
    }
    String status = o.sourceResultStatus == null ? "" : o.sourceResultStatus;
    if (status.contains("作废") || status.contains("取消") || status.contains("删除")
        || status.toLowerCase(java.util.Locale.ROOT).contains("cancel")
        || status.toLowerCase(java.util.Locale.ROOT).contains("invalid"))
      reasons.add("来源结果状态为作废/取消");
    return reasons;
  }

  /** Mark a copy-ready observation as source-auto-attributed (caller copies first if needed). */
  public static void markAutoAttributed(Observation o) {
    o.encounterLinkStatus = AUTO;
    o.clinicalUse = "review";
    o.qualityStatus = "valid";
    o.qualityNote = "来源自动归属：按患者键关联且自动校验通过（单位/范围/时间/状态），"
        + "报告时间作观察时间；医生复核可推翻，非稳定基线确认";
  }
}
