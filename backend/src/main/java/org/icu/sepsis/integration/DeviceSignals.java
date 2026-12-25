package org.icu.sepsis.integration;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.bson.Document;
import org.icu.sepsis.domain.Domain.Observation;

/**
 * Organ-support device signals from the three SmartCare locations probed in the
 * 2026 Q3 real-data validation (docs/65 section 9):
 *
 * <ol>
 *   <li>{@code nurseRecords.desc} — current-shift treatment state in free text
 *       (main signal; pause/stop/standby wording must not light the organ);
 *   <li>{@code tubeExe.type} in {ECMO, IABP, 透析管} — cannula in place
 *       (fallback presence; {@code valid} is unreliable and never used,
 *       {@code pid} is a string; 中心静脉导管 is not CRRT, 腹膜透析管 is not CRRT);
 *   <li>bedside {@code param_CRRT_*} / {@code param_ECMO*} / {@code param_iabp*}
 *       device parameters — machine-running corroboration.
 * </ol>
 *
 * <p>Signals map onto the boolean codes the decision layer already consumes
 * (RRT_ACTIVE / ECMO_VV_ACTIVE / ECMO_VA_ACTIVE / ECMO_ACTIVE / IABP_ACTIVE /
 * CHRONIC_DIALYSIS) plus *_PRESENT presence codes. Presence without confirmed
 * running state blocks green but does not light orange ("装置在位、治疗状态待核").
 * Parsing helpers are pure/static so they are unit-testable without Mongo.
 */
final class DeviceSignals {
  private DeviceSignals() {}

  /** Wording that means the device is NOT currently treating the patient. */
  static final List<String> STOP_WORDS =
      List.of("暂停", "下机", "备用", "结束", "拟行", "拟上机", "拔除", "撤机", "停机", "停止", "回血下机", "未行", "取消");
  static final List<String> START_WORDS =
      List.of("开始", "继续", "行", "上机", "启动", "维持", "治疗中", "运行");

  static boolean mentionsRrt(String text) {
    if (text == null) return false;
    String t = text.toUpperCase(Locale.ROOT);
    return t.contains("CRRT") || t.contains("CVVH") || t.contains("CVVHD")
        || text.contains("血液净化") || text.contains("连续性肾脏替代") || text.contains("连续肾脏替代")
        || text.contains("肾脏替代治疗");
  }

  static boolean mentionsEcmo(String text) {
    return text != null && (text.toUpperCase(Locale.ROOT).contains("ECMO") || text.contains("体外膜肺"));
  }

  static boolean mentionsIabp(String text) {
    return text != null && (text.toUpperCase(Locale.ROOT).contains("IABP")
        || text.contains("主动脉内球囊反搏") || text.contains("球囊反搏"));
  }

  static boolean chronicDialysisText(String text) {
    return text != null && (text.contains("维持透析") || text.contains("维持性血液透析")
        || text.contains("规律透析") || text.contains("长期透析"));
  }

  /** True when the note describes a stopped/paused/planned state rather than running treatment. */
  static boolean stoppedWording(String text) {
    if (text == null) return false;
    for (String w : STOP_WORDS) if (text.contains(w)) return true;
    return false;
  }

  /** ECMO mode from text: "vv" | "va" | "unknown-mode" | null when ECMO not mentioned. */
  static String ecmoMode(String text) {
    if (!mentionsEcmo(text)) return null;
    String t = text.toUpperCase(Locale.ROOT).replace(" ", "");
    if (t.contains("VV-ECMO") || t.contains("V-VECMO") || t.contains("VVECMO")
        || text.contains("静脉-静脉") || text.contains("静脉静脉")) return "vv";
    if (t.contains("VA-ECMO") || t.contains("V-AECMO") || t.contains("VAECMO")
        || text.contains("静脉-动脉") || text.contains("静脉动脉")) return "va";
    return "unknown-mode";
  }

  /**
   * Tube lifecycle at {@code asOf}: started, and no recorded end at/before asOf.
   * {@code valid} is deliberately ignored (ECMO valid=true was 0 in Q3 data).
   */
  static boolean tubeInPlaceAt(Document tube, Instant asOf) {
    Instant start = toInstant(tube.get("startTime"));
    if (start == null || start.isAfter(asOf)) return false;
    for (String field : List.of("endTime", "removeTime", "pullTime", "extubationTime")) {
      Instant end = toInstant(tube.get(field));
      if (end != null && !end.isAfter(asOf)) return false;
    }
    Object unplanned = tube.get("unPlannedEndTube");
    Instant unplannedAt = toInstant(unplanned);
    if (unplannedAt != null && !unplannedAt.isAfter(asOf)) return false;
    if (Boolean.TRUE.equals(unplanned)) return false;
    if (unplanned instanceof String) {
      String s = (String) unplanned;
      if (!s.isBlank() && !"false".equalsIgnoreCase(s.trim())
          && !"null".equalsIgnoreCase(s.trim())) return false;
    }
    Object records = tube.get("tubeRecordList");
    if (records instanceof List) {
      for (Object raw : (List<?>) records) {
        if (!(raw instanceof Document)) continue;
        Document rec = (Document) raw;
        Instant t = firstInstant(rec, "time", "recordTime", "createTime", "date");
        if (t == null || t.isAfter(asOf)) continue;
        String text = String.valueOf(rec.getOrDefault("desc",
            rec.getOrDefault("content", rec.getOrDefault("name", ""))));
        if (text.contains("拔除") || text.contains("拔管") || text.contains("撤除")) return false;
      }
    }
    return true;
  }

  /** Presence code for a tube type, or null when the type is not a support device. */
  static String tubePresenceCode(String type) {
    if (type == null) return null;
    return switch (type.trim()) {
      case "ECMO" -> "ECMO_PRESENT";
      case "IABP" -> "IABP_PRESENT";
      case "透析管" -> "RRT_PRESENT";
      default -> null; // 中心静脉导管 / 腹膜透析管 etc. never imply CRRT
    };
  }

  static Instant firstInstant(Document d, String... fields) {
    for (String f : fields) {
      Instant t = toInstant(d.get(f));
      if (t != null) return t;
    }
    return null;
  }

  static Instant toInstant(Object raw) {
    if (raw instanceof Date) return ((Date) raw).toInstant();
    if (raw instanceof Instant) return (Instant) raw;
    if (raw instanceof Number) return Instant.ofEpochMilli(((Number) raw).longValue());
    return null;
  }

  static Observation signal(String patientId, String encounterId, String department,
      String code, Instant eventTime, String sourceSystem, String sourceRecordId, String note) {
    var o = new Observation();
    o.id = sourceSystem + ":" + sourceRecordId + ":" + code;
    o.patientId = patientId;
    o.encounterId = encounterId;
    o.department = department;
    o.simulated = false;
    o.parameterCode = code;
    o.value = 1.0;
    o.unit = "boolean";
    o.eventTime = eventTime;
    o.sourceSystem = sourceSystem;
    o.sourceRecordId = sourceRecordId;
    o.qualityStatus = "valid";
    o.timeBasis = "observed";
    o.ingestTimeBasis = "unknown";
    o.encounterLinkStatus = "source_patient_record";
    o.clinicalUse = "review";
    o.qualityNote = note;
    return o;
  }

  /** Nurse-note device signals: running treatment lights, stopped wording only marks presence. */
  static List<Observation> fromNurseNote(String patientId, String encounterId, String department,
      String desc, Instant eventTime, String sourceRecordId) {
    var out = new ArrayList<Observation>();
    if (desc == null || eventTime == null) return out;
    boolean stopped = stoppedWording(desc);
    String src = "SmartCare.nurseRecords";
    if (chronicDialysisText(desc)) {
      out.add(signal(patientId, encounterId, department, "CHRONIC_DIALYSIS", eventTime, src,
          sourceRecordId, "护理记录提及维持/规律透析背景"));
    }
    if (mentionsRrt(desc)) {
      out.add(signal(patientId, encounterId, department,
          stopped ? "RRT_PRESENT" : "RRT_ACTIVE", eventTime, src, sourceRecordId,
          stopped ? "护理记录提及血液净化但为暂停/下机/备用语境，装置在位、治疗状态待核"
              : "护理记录示血液净化治疗中"));
    }
    String mode = ecmoMode(desc);
    if (mode != null) {
      String code = stopped ? "ECMO_PRESENT"
          : "vv".equals(mode) ? "ECMO_VV_ACTIVE" : "va".equals(mode) ? "ECMO_VA_ACTIVE" : "ECMO_ACTIVE";
      out.add(signal(patientId, encounterId, department, code, eventTime, src, sourceRecordId,
          stopped ? "护理记录提及ECMO但为暂停/下机语境，装置在位、治疗状态待核"
              : "护理记录示ECMO治疗中（模式" + mode + "）"));
    }
    if (mentionsIabp(desc)) {
      out.add(signal(patientId, encounterId, department,
          stopped ? "IABP_PRESENT" : "IABP_ACTIVE", eventTime, src, sourceRecordId,
          stopped ? "护理记录提及IABP但为暂停/撤除语境，装置在位、治疗状态待核"
              : "护理记录示IABP治疗中"));
    }
    return out;
  }
}
