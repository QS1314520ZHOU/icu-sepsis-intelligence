package org.icu.sepsis.deterioration;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.icu.sepsis.domain.Domain.Observation;

/**
 * Six-system status + classic SOFA (Vincent 1996 / Sepsis-3 Table 1) per organ.
 *
 * <p>Threshold provenance (docs/65): SOFA bands per Sepsis-3 (Singer, JAMA 2016); MAP 65 /
 * lactate 2 per SSC 2021; AKI per KDIGO 2012 (in DeteriorationService.aki); S/F screening
 * thresholds 315/235 per Rice 2007 (SpO2 &lt;= 97% only) — S/F is a screening gate, never
 * written into the classic SOFA score. SOFA-2 (JAMA 2025) is not used for scoring or delta.
 *
 * <p>Safety semantics: missing data is never scored 0 and never shown as normal; organ
 * support (ventilator / vasopressor / RRT / ECMO / IABP) is a "must not be green" floor
 * signal labelled as support, not by itself a dysfunction diagnosis. Green requires the
 * completeness gates below, not merely one fresh value.
 */
final class OrganSofaRules {
  static final String VERSION = "organ-sofa-classic-v1";
  private static final Duration DAY = Duration.ofHours(24);
  private static final Duration SUPPORT_FRESH = Duration.ofHours(6);

  private OrganSofaRules() {}

  /** Support signals derived from scoped observations. Unknown source = absent, never inferred. */
  static final class Support {
    String respRoute; // invasive | niv | hfno | none | unknown
    Instant respRouteAt;
    Instant respRouteSince; // earliest continuous record of the current route, if known
    boolean respRouteStartProven; // >=2 chained records or a prior different route proves start
    boolean rrtPresent; // cannula/device in place, running state unconfirmed
    boolean ecmoPresent;
    boolean iabpPresent;
    boolean vasopressor;
    Double vasopressorDose; // norepinephrine-equivalent ug/kg/min, only if explicitly recorded
    boolean rrt;
    boolean chronicDialysis;
    String ecmo; // vv | va | unknown-mode | null
    boolean iabp;
    final List<String> labels = new ArrayList<>();
  }

  static Support support(List<Observation> rows, Instant now) {
    var s = new Support();
    // Oxygen route: latest record within freshness window wins; an explicit "none/home"
    // record supersedes older invasive records (support stopped -> signal decays).
    var routes = rows.stream()
        .filter(o -> ("OXYGEN_ROUTE".equals(o.parameterCode) || "RESP_SUPPORT".equals(o.parameterCode))
            && o.text != null && fresh(o, now, SUPPORT_FRESH))
        .sorted(Comparator.comparing(o -> o.eventTime)).collect(Collectors.toList());
    if (!routes.isEmpty()) {
      var last = routes.get(routes.size() - 1);
      s.respRoute = classifyRoute(last.text);
      s.respRouteAt = last.eventTime;
      Instant since = last.eventTime;
      for (int i = routes.size() - 1; i >= 0; i--) {
        if (!classifyRoute(routes.get(i).text).equals(s.respRoute)) break;
        since = routes.get(i).eventTime;
      }
      s.respRouteSince = since;
      final Instant routeSince = since;
      long chained = routes.stream().filter(o -> classifyRoute(o.text).equals(s.respRoute)
          && !o.eventTime.isBefore(routeSince)).count();
      boolean priorDifferent = routes.stream()
          .anyMatch(o -> o.eventTime.isBefore(routeSince) && !classifyRoute(o.text).equals(s.respRoute));
      // A single route record cannot prove support started <6h ago (Q3 validation:
      // it may be a late charting of long-standing ventilation).
      s.respRouteStartProven = chained >= 2 || priorDifferent;
    }
    if (boolActive(rows, "VENTILATOR_ACTIVE", now)) { s.respRoute = "invasive"; }
    var vaso = latest(rows, "VASOPRESSOR_ACTIVE", now, SUPPORT_FRESH);
    s.vasopressor = vaso != null && vaso.value != null && vaso.value == 1;
    var dose = latest(rows, "VASOPRESSOR_DOSE", now, SUPPORT_FRESH);
    if (dose != null && dose.value != null && dose.value > 0) { s.vasopressor = true; s.vasopressorDose = dose.value; }
    s.rrt = boolActive(rows, "RRT_ACTIVE", now) || textHit(rows, now, "CRRT", "连续性肾脏替代", "连续肾脏替代", "血液净化", "肾脏替代治疗");
    s.chronicDialysis = boolActive(rows, "CHRONIC_DIALYSIS", now)
        || textHit(rows, now, "维持透析", "维持性血液透析", "规律透析", "长期透析");
    s.rrtPresent = boolActive(rows, "RRT_PRESENT", now);
    s.ecmoPresent = boolActive(rows, "ECMO_PRESENT", now);
    s.iabpPresent = boolActive(rows, "IABP_PRESENT", now);
    // A newer nurse note saying paused/stopped vetoes an older machine-parameter
    // "active" signal: downgrade to presence (blocks green, does not light orange).
    if (s.rrt && pausedAfter(rows, "RRT_PRESENT", "RRT_ACTIVE", now)) { s.rrt = false; s.rrtPresent = true; }
    if (boolActive(rows, "ECMO_VV_ACTIVE", now)) s.ecmo = "vv";
    else if (boolActive(rows, "ECMO_VA_ACTIVE", now)) s.ecmo = "va";
    else if (boolActive(rows, "ECMO_ACTIVE", now)) s.ecmo = "unknown-mode";
    else {
      String mode = textEcmoMode(rows, now);
      if (mode != null) s.ecmo = mode;
    }
    s.iabp = boolActive(rows, "IABP_ACTIVE", now) || textHit(rows, now, "IABP", "主动脉内球囊反搏", "球囊反搏");
    if (s.iabp && pausedAfter(rows, "IABP_PRESENT", "IABP_ACTIVE", now)) { s.iabp = false; s.iabpPresent = true; }
    if (s.ecmo != null && pausedAfter(rows, "ECMO_PRESENT", "ECMO_ACTIVE", now)
        && pausedAfter(rows, "ECMO_PRESENT", "ECMO_VV_ACTIVE", now)
        && pausedAfter(rows, "ECMO_PRESENT", "ECMO_VA_ACTIVE", now)) { s.ecmo = null; s.ecmoPresent = true; }
    if ("invasive".equals(s.respRoute)) s.labels.add("有创呼吸支持中");
    if ("niv".equals(s.respRoute)) s.labels.add("无创呼吸支持中");
    if (s.vasopressor) s.labels.add("升压药支持中");
    if (s.rrt && !s.chronicDialysis) s.labels.add("RRT中·指征待核对");
    if (s.chronicDialysis) s.labels.add("维持透析背景");
    if ("vv".equals(s.ecmo)) s.labels.add("VV-ECMO支持中");
    if ("va".equals(s.ecmo)) s.labels.add("VA-ECMO支持中");
    if ("unknown-mode".equals(s.ecmo)) s.labels.add("ECMO中·模式待核对");
    if (s.iabp) s.labels.add("IABP支持中");
    if (s.rrtPresent && !s.rrt) s.labels.add("透析装置在位·治疗状态待核");
    if (s.ecmoPresent && s.ecmo == null) s.labels.add("ECMO装置在位·治疗状态待核");
    if (s.iabpPresent && !s.iabp) s.labels.add("IABP装置在位·治疗状态待核");
    return s;
  }

  static String classifyRoute(String text) {
    if (text == null) return "unknown";
    String t = text.trim();
    if (t.isEmpty()) return "unknown";
    if (t.contains("家用呼吸机") || t.contains("家庭呼吸机") || t.equals("家用")) return "none";
    // SmartCare bedside route abbreviations (same mapping as ICU-08 icu08Arm).
    if (Set.of("管辅","切辅","管氧","切氧","管文","切文","T管","带管自主","高频").contains(t)) return "invasive";
    if (Set.of("无创呼吸机","无创高频").contains(t)) return "niv";
    if (Set.of("管高","切高").contains(t)) return "hfno";
    if (Set.of("无","自主呼吸","鼻塞","鼻罩","箱氧","储氧","鼻氧","鼻管辅","低流量","低流量用氧","低流量箱氧","未吸氧","拒绝","拒绝吸氧","暂停吸氧","文丘里","球囊","呼吸球囊","球囊通气","简易呼吸器","鼻").contains(t)) return "none";
    if (t.contains("气管插管") || t.contains("气管切开") || t.contains("有创") || t.equalsIgnoreCase("invasive")) return "invasive";
    if (t.contains("无创") || t.equalsIgnoreCase("niv") || t.equalsIgnoreCase("bipap") || t.equalsIgnoreCase("cpap")) return "niv";
    if (t.contains("高流量") || t.equalsIgnoreCase("hfno") || t.equalsIgnoreCase("hfnc")) return "hfno";
    if (t.contains("鼻导管") || t.contains("面罩") || t.contains("吸氧") || t.contains("未吸氧")
        || t.contains("空气") || t.equalsIgnoreCase("none")) return "none";
    return "unknown";
  }

  private static boolean boolActive(List<Observation> rows, String code, Instant now) {
    var o = latest(rows, code, now, SUPPORT_FRESH);
    return o != null && o.value != null && o.value == 1;
  }

  /** Paused/stopped/planned wording never lights the organ (Q3: ~1/4 of nurse-note
      device mentions co-occur with pause/stop context). */
  static boolean stoppedWording(String text) {
    if (text == null) return false;
    for (String w : List.of("暂停", "下机", "备用", "结束", "拟行", "拟上机", "拔除", "撤机",
        "停机", "停止", "回血下机", "未行", "取消")) if (text.contains(w)) return true;
    return false;
  }

  /** Keyword recognition only on treatment/device/order-like records, never diagnosis text.
      Treatment text stays fresh 12h (nurse-note cadence); stopped wording is filtered. */
  private static boolean textHit(List<Observation> rows, Instant now, String... keywords) {
    for (var o : rows) {
      if (!isTreatmentRecord(o) || o.text == null || !fresh(o, now, Duration.ofHours(12))) continue;
      if (stoppedWording(o.text)) continue;
      for (String k : keywords) if (o.text.contains(k)) return true;
    }
    return false;
  }

  /** Latest nurse-note presence (paused) signal is at/after the latest active signal. */
  private static boolean pausedAfter(List<Observation> rows, String presentCode,
      String activeCode, Instant now) {
    var present = latest(rows, presentCode, now, Duration.ofHours(12));
    if (present == null || present.value == null || present.value != 1) return false;
    if (present.sourceSystem == null || !present.sourceSystem.contains("nurseRecords")) return false;
    var active = latest(rows, activeCode, now, SUPPORT_FRESH);
    return active == null || !present.eventTime.isBefore(active.eventTime);
  }

  private static String textEcmoMode(List<Observation> rows, Instant now) {
    String found = null;
    for (var o : rows) {
      if (!isTreatmentRecord(o) || o.text == null || !fresh(o, now, Duration.ofHours(12))) continue;
      if (stoppedWording(o.text)) continue;
      String t = o.text.toUpperCase(Locale.ROOT);
      if (!t.contains("ECMO") && !o.text.contains("体外膜肺")) continue;
      if (t.contains("VV") || o.text.contains("静脉-静脉") || o.text.contains("静脉静脉")) return "vv";
      if (t.contains("VA") || o.text.contains("静脉-动脉") || o.text.contains("静脉动脉")) return "va";
      found = "unknown-mode";
    }
    return found;
  }

  private static boolean isTreatmentRecord(Observation o) {
    return Set.of("SUPPORT_DEVICE", "TREATMENT_ORDER", "ORDER", "DEVICE", "TREATMENT")
        .contains(o.parameterCode == null ? "" : o.parameterCode);
  }

  // ---------- observation helpers (valid, confirmed, in-window only) ----------

  static boolean usable(Observation o) {
    // PhysiologicRanges: artifact gate (SBP=0 etc.), mirrors ClinicalRules.valid.
    return o.value != null && Double.isFinite(o.value) && "valid".equals(o.qualityStatus)
        && !"context_only".equals(o.clinicalUse) && !"unconfirmed".equals(o.encounterLinkStatus)
        && org.icu.sepsis.domain.PhysiologicRanges.plausible(o.parameterCode, o.value);
  }

  private static boolean fresh(Observation o, Instant now, Duration age) {
    return o.eventTime != null && !o.eventTime.isAfter(now) && !o.eventTime.isBefore(now.minus(age))
        && (o.ingestTime == null || !o.ingestTime.isAfter(now));
  }

  static List<Observation> window(List<Observation> rows, String code, Instant now, Duration age) {
    return rows.stream().filter(o -> code.equals(o.parameterCode) && usable(o) && fresh(o, now, age))
        .sorted(Comparator.comparing(o -> o.eventTime)).collect(Collectors.toList());
  }

  static Observation latest(List<Observation> rows, String code, Instant now, Duration age) {
    var w = window(rows, code, now, age);
    return w.isEmpty() ? null : w.get(w.size() - 1);
  }

  private static Double worstMin(List<Observation> rows, String code, Instant now, Duration age) {
    Double out = null;
    for (var o : window(rows, code, now, age)) if (out == null || o.value < out) out = o.value;
    return out;
  }

  private static Double worstMax(List<Observation> rows, String code, Instant now, Duration age) {
    Double out = null;
    for (var o : window(rows, code, now, age)) if (out == null || o.value > out) out = o.value;
    return out;
  }

  /** Labs only score with a recognized unit; unrecognized units are missing, not assumed. */
  private static boolean labUnitOk(String code, String unit) {
    if (unit == null) return false;
    if ("PLT".equals(code)) return unit.replace("×", "").trim().equalsIgnoreCase("10^9/L");
    return Set.of("μmol/L", "µmol/L", "umol/L", "micromol/L").contains(unit.trim());
  }

  private static Double worstMaxLab(List<Observation> rows, String code, Instant now) {
    Double out = null;
    for (var o : window(rows, code, now, DAY))
      if (labUnitOk(code, o.unit) && (out == null || o.value > out)) out = o.value;
    return out;
  }

  private static Double worstMinLab(List<Observation> rows, String code, Instant now) {
    Double out = null;
    for (var o : window(rows, code, now, DAY))
      if (labUnitOk(code, o.unit) && (out == null || o.value < out)) out = o.value;
    return out;
  }

  private static Map<String, Object> organ(String status, Integer sofa, String detail,
      List<String> missing, String supportLabel) {
    var m = new LinkedHashMap<String, Object>();
    m.put("status", status);
    m.put("sofaScore", sofa);
    m.put("detail", detail);
    m.put("sofaMissing", missing);
    m.put("supportLabel", supportLabel);
    return m;
  }

  /**
   * Evaluate all six organs. {@code aki}/{@code urine} are the existing KDIGO pathway maps.
   * Returns organ key -> {status, sofaScore, detail, sofaMissing, supportLabel}.
   */
  static Map<String, Map<String, Object>> evaluate(List<Observation> rows, Instant now,
      Map<String, Object> aki, Map<String, Object> urine) {
    var sup = support(rows, now);
    var out = new LinkedHashMap<String, Map<String, Object>>();
    out.put("respiratory", respiratory(rows, now, sup));
    out.put("circulatory", circulatory(rows, now, sup));
    out.put("renal", renal(rows, now, sup, aki, urine));
    out.put("coagulation", coagulation(rows, now));
    out.put("hepatic", hepatic(rows, now));
    out.put("neurologic", neurologic(rows, now));
    return out;
  }

  private static Map<String, Object> respiratory(List<Observation> rows, Instant now, Support sup) {
    boolean vent = "invasive".equals(sup.respRoute) || "niv".equals(sup.respRoute);
    boolean ecmo = "vv".equals(sup.ecmo) || "unknown-mode".equals(sup.ecmo);
    String label = ecmo ? ("vv".equals(sup.ecmo) ? "VV-ECMO支持中" : "ECMO中·模式待核对")
        : vent ? ("invasive".equals(sup.respRoute) ? "有创呼吸支持中" : "无创呼吸支持中") : null;
    Double pf = worstMin(rows, "PF_RATIO", now, DAY);
    Integer sofa = null;
    List<String> missing = new ArrayList<>();
    if (pf != null) {
      sofa = pf >= 400 ? 0 : pf >= 300 ? 1 : pf >= 200 ? 2 : (vent || ecmo) ? (pf >= 100 ? 3 : 4) : 2;
      // Classic SOFA 3/4 requires respiratory support; unknown support status caps the
      // score at 2 and must be labelled incomplete, never read as confirmed no-support.
      if (pf < 200 && !vent && !ecmo && (sup.respRoute == null || "unknown".equals(sup.respRoute)))
        missing.add("呼吸支持状态（P/F<200时SOFA呼吸3/4分需确认，当前按2分下限标注）");
    } else missing.add("氧合指数P/F（24h内）");
    // S/F screening pair (Rice 2007): SpO2 <= 97% only; >97% is not extrapolated.
    Double sf = pairedSf(rows, now);
    var spo2 = latest(rows, "SPO2", now, Duration.ofHours(2));
    var rr = latest(rows, "RR", now, Duration.ofHours(2));
    boolean rrTrigger = rr != null && rr.value >= 22;
    boolean hypoxemia = spo2 != null && spo2.value < 90;
    // Post-operative short ventilation exception: <6h of support with normal oxygenation
    // is labelled, not orange. Unknown start time never qualifies for the exception.
    boolean shortVent = vent && !ecmo && sup.respRouteStartProven && sup.respRouteSince != null
        && Duration.between(sup.respRouteSince, now).compareTo(Duration.ofHours(6)) < 0
        && ((pf != null && pf > 300) || (sf != null && sf > 315));
    if (ecmo) return organ("review_required", sofa,
        label + "，需复核呼吸功能与支持指征；支持本身不等于功能障碍分级", missing, label);
    if (vent && !shortVent) return organ("review_required", sofa,
        label + "，需复核氧合与支持指征；支持本身不等于功能障碍分级", missing, label);
    if (sofa != null && sofa >= 2) return organ("review_required", sofa,
        "24h最差氧合指数对应SOFA呼吸" + sofa + "分，需复核", missing, label);
    if (sf != null && sf <= 235) return organ("review_required", sofa,
        "配对S/F≤235（约P/F≤200筛查界值），需复核氧合", missing, label);
    if (hypoxemia) return organ("review_required", sofa, "SpO2<90%，需复核氧合与吸氧条件", missing, label);
    if (rrTrigger) return organ("review_required", sofa, "呼吸频率≥22次/分，需复核", missing, label);
    boolean oxygenationOk = (pf != null && pf >= 300) || (sf != null && sf > 315)
        || (spo2 != null && spo2.value >= 94 && fio2Low(rows, now));
    if (oxygenationOk && !vent && !sup.ecmoPresent) return organ("no_observed_trigger", sofa,
        "氧合门槛已评估且未触发；不能据此排除呼吸功能障碍", missing, label);
    if (sup.ecmoPresent && !ecmo) return organ("unknown", sofa,
        "ECMO装置在位、治疗状态待核，暂不判定为未触发", missing, "ECMO装置在位·治疗状态待核");
    if (shortVent) return organ("unknown", sofa,
        label + "（<6h且氧合未触发，围术期短时通气待核对），暂不判定", missing, label);
    if (spo2 != null && spo2.value > 97 && sf == null && pf == null) missing.add("SpO2>97%时S/F不可靠，需P/F或降低吸氧后复测");
    return organ("unknown", sofa, "无可用氧合评估（P/F或配对S/F），当前无法评估", missing, label);
  }

  private static boolean fio2Low(List<Observation> rows, Instant now) {
    var fio2 = latest(rows, "FIO2", now, Duration.ofHours(2));
    return fio2 != null && fio2.value >= 21 && fio2.value <= 40;
  }

  private static Double pairedSf(List<Observation> rows, Instant now) {
    var spo2s = window(rows, "SPO2", now, Duration.ofHours(2));
    var fio2s = window(rows, "FIO2", now, Duration.ofHours(2));
    Double worst = null;
    for (var s : spo2s) {
      if (s.value < 50 || s.value > 97) continue;
      for (var f : fio2s) {
        if (f.value < 21 || f.value > 100) continue;
        if (Duration.between(s.eventTime, f.eventTime).abs().compareTo(Duration.ofMinutes(15)) > 0) continue;
        double sf = s.value / (f.value / 100.0);
        if (worst == null || sf < worst) worst = sf;
      }
    }
    return worst;
  }

  private static Map<String, Object> circulatory(List<Observation> rows, Instant now, Support sup) {
    boolean mech = "va".equals(sup.ecmo) || "unknown-mode".equals(sup.ecmo) || sup.iabp;
    String label = sup.vasopressor ? "升压药支持中"
        : "va".equals(sup.ecmo) ? "VA-ECMO支持中" : sup.iabp ? "IABP支持中"
        : "unknown-mode".equals(sup.ecmo) ? "ECMO中·模式待核对" : null;
    Double mapWorst = null;
    for (String code : List.of("MAP", "MAP_IBP", "MAP_NIBP")) {
      Double v = worstMin(rows, code, now, DAY);
      if (v != null && (mapWorst == null || v < mapWorst)) mapWorst = v;
    }
    Integer sofa = null;
    List<String> missing = new ArrayList<>();
    if (sup.vasopressor) {
      // Classic SOFA: any vasopressor >= 2; norepi/epi <=0.1 -> 3, >0.1 -> 4 ug/kg/min.
      sofa = sup.vasopressorDose == null ? 2 : sup.vasopressorDose > 0.1 ? 4 : 3;
      if (sup.vasopressorDose == null) missing.add("升压药剂量（按最低档2分标注）");
    } else if (mapWorst != null) sofa = mapWorst >= 70 ? 0 : 1;
    else missing.add("平均动脉压（24h内）");
    var mapLatest = latestAny(rows, now, Duration.ofHours(2), "MAP", "MAP_IBP", "MAP_NIBP");
    var sbpLatest = latestAny(rows, now, Duration.ofHours(2), "SBP", "SBP_IBP", "SBP_NIBP");
    var lactate = latest(rows, "LACTATE", now, Duration.ofHours(6));
    if (mech) return organ("review_required", sofa, label + "，需复核循环功能与支持指征", missing, label);
    if (sup.vasopressor) return organ("review_required", sofa,
        "升压药支持中，需复核循环功能；用药维持血压不等于未触发", missing, label);
    if (mapLatest != null && mapLatest.value < 65) return organ("review_required", sofa,
        "平均动脉压<65mmHg（SSC 2021目标界值），需复核", missing, label);
    if (sbpLatest != null && sbpLatest.value < 90) return organ("review_required", sofa,
        "收缩压<90mmHg，需复核（本地核对阈值，待临床定版）", missing, label);
    if (lactate != null && lactate.value >= 2) return organ("review_required", sofa,
        "乳酸≥2mmol/L，需结合灌注复核", missing, label);
    boolean bpOk = mapLatest != null && mapLatest.value >= 65
        && (sbpLatest == null || sbpLatest.value >= 90);
    boolean perfusionOk = lactate != null && lactate.value < 2;
    if (bpOk && perfusionOk && !sup.ecmoPresent && !sup.iabpPresent)
      return organ("no_observed_trigger", sofa,
        "血压与乳酸已评估且未触发；不能据此排除循环功能障碍", missing, label);
    if (sup.ecmoPresent || sup.iabpPresent) return organ("unknown", sofa,
        "机械循环支持装置在位、治疗状态待核，暂不判定为未触发", missing,
        sup.ecmoPresent ? "ECMO装置在位·治疗状态待核" : "IABP装置在位·治疗状态待核");
    if (bpOk && lactate == null) missing.add("乳酸（灌注评估）");
    if (mapLatest == null && sbpLatest == null) missing.add("当前血压");
    return organ("unknown", sofa, "血压与灌注指标未齐备，当前无法完整评估", missing, label);
  }

  private static Observation latestAny(List<Observation> rows, Instant now, Duration age, String... codes) {
    Observation out = null;
    for (String code : codes) {
      var o = latest(rows, code, now, age);
      if (o != null && (out == null || o.eventTime.isAfter(out.eventTime))) out = o;
    }
    return out;
  }

  private static Map<String, Object> renal(List<Observation> rows, Instant now, Support sup,
      Map<String, Object> aki, Map<String, Object> urine) {
    String label = sup.chronicDialysis ? "维持透析背景" : sup.rrt ? "RRT中·指征待核对"
        : sup.rrtPresent ? "透析装置在位·治疗状态待核" : null;
    Double crea = worstMaxLab(rows, "CREA", now);
    Integer sofa = null;
    List<String> missing = new ArrayList<>();
    if (crea != null) sofa = crea < 110 ? 0 : crea < 171 ? 1 : crea < 300 ? 2 : crea <= 440 ? 3 : 4;
    Double urine24 = urine24Total(urine);
    if (urine24 != null) {
      int u = urine24 < 200 ? 4 : urine24 < 500 ? 3 : 0;
      sofa = sofa == null ? u : Math.max(sofa, u);
    }
    if (sofa == null) missing.add("肌酐（24h内已核验）或完整24h尿量");
    // Creatinine alone can underestimate renal SOFA when the 24h urine window is
    // incomplete; label it instead of presenting the sub-score as complete.
    else if (urine24 == null) missing.add("完整24h尿量窗（肾SOFA当前仅按肌酐，可能低估）");
    else if (crea == null) missing.add("肌酐（24h内已核验，肾SOFA当前仅按尿量，可能低估）");
    boolean akiCandidate = "candidate".equals(aki.get("status"))
        || "candidate".equals(urine.get("status"))
        || Boolean.TRUE.equals(aki.get("historicalActive"));
    if (sup.rrt && !sup.chronicDialysis) return organ("review_required", sofa,
        "RRT中·指征待核对（KDIGO 3期参考需核对指征），需复核肾功能", missing, label);
    if (akiCandidate) return organ("review_required", sofa,
        String.valueOf(aki.get("detail")), missing, label);
    if (sofa != null && sofa >= 2) return organ("review_required", sofa,
        "24h最差肌酐/尿量对应SOFA肾脏" + sofa + "分，需复核", missing, label);
    if (sofa != null && sup.rrtPresent && !sup.chronicDialysis) return organ("unknown", sofa,
        "透析装置在位、治疗状态待核，暂不判定为未触发", missing, label);
    if (sofa != null) return organ("no_observed_trigger", sofa,
        "肌酐/尿量已评估且未触发（SOFA肾脏" + sofa + "分）；不能据此排除AKI", missing, label);
    if (sup.rrtPresent && !sup.chronicDialysis) return organ("unknown", null,
        "透析装置在位、治疗状态待核，且无已核验肌酐或完整尿量窗口，当前无法评估", missing, label);
    return organ("unknown", null, "无已核验肌酐或完整尿量窗口，当前无法评估", missing, label);
  }

  private static Double urine24Total(Map<String, Object> urine) {
    if (!(urine.get("windows") instanceof List)) return null;
    for (Object raw : (List<?>) urine.get("windows")) {
      if (raw instanceof Map) {
        var w = (Map<?, ?>) raw;
        if (Integer.valueOf(24).equals(w.get("hours")) && w.get("totalMl") instanceof Number
            && Integer.valueOf(24).equals(w.get("coveredHours")))
          return ((Number) w.get("totalMl")).doubleValue();
      }
    }
    return null;
  }

  private static Map<String, Object> coagulation(List<Observation> rows, Instant now) {
    Double plt = worstMinLab(rows, "PLT", now);
    if (plt == null) return organ("unknown", null, "无已核验血小板（24h内），当前无法评估",
        List.of("血小板（24h内已核验）"), null);
    int sofa = plt >= 150 ? 0 : plt >= 100 ? 1 : plt >= 50 ? 2 : plt >= 20 ? 3 : 4;
    if (sofa >= 2) return organ("review_required", sofa,
        "24h最低血小板对应SOFA凝血" + sofa + "分，需复核", List.of(), null);
    return organ("no_observed_trigger", sofa,
        "血小板已评估且未触发（SOFA凝血" + sofa + "分）；不能据此排除凝血功能障碍", List.of(), null);
  }

  private static Map<String, Object> hepatic(List<Observation> rows, Instant now) {
    Double tbil = worstMaxLab(rows, "TBIL", now);
    if (tbil == null) return organ("unknown", null, "无已核验总胆红素（24h内），当前无法评估",
        List.of("总胆红素（24h内已核验）"), null);
    int sofa = tbil < 20 ? 0 : tbil < 33 ? 1 : tbil < 102 ? 2 : tbil <= 204 ? 3 : 4;
    if (sofa >= 2) return organ("review_required", sofa,
        "24h最高总胆红素对应SOFA肝脏" + sofa + "分，需复核", List.of(), null);
    return organ("no_observed_trigger", sofa,
        "总胆红素已评估且未触发（SOFA肝脏" + sofa + "分）；不能据此排除肝功能障碍", List.of(), null);
  }

  private static Map<String, Object> neurologic(List<Observation> rows, Instant now) {
    // GCS freshness 6h (ICU assessment cadence); SOFA window 24h worst.
    var rass = latest(rows, "RASS", now, Duration.ofHours(6));
    boolean deepSedation = rass != null && rass.value <= -3;
    var gcsWindow = window(rows, "GCS", now, DAY);
    List<String> missing = new ArrayList<>();
    if (deepSedation) {
      // Use the last pre-sedation GCS (before the deep-sedation RASS record) if available.
      Observation pre = null;
      for (var o : gcsWindow) if (o.eventTime.isBefore(rass.eventTime)) pre = o;
      if (pre == null) {
        missing.add("镇静前GCS");
        return organ("unknown", null, "深镇静背景（RASS≤-3），GCS不可评估；无镇静前值，不直接判定",
            missing, "深镇静·意识不可评估");
      }
      int sofa = gcsScore(pre.value);
      return organ(sofa >= 1 ? "review_required" : "unknown", sofa,
          "深镇静背景，采用镇静前GCS计分并标注；当前意识不可评估", missing, "深镇静·意识不可评估");
    }
    if (gcsWindow.isEmpty()) {
      missing.add("GCS（24h内）");
      return organ("unknown", null, "无GCS记录（24h内），当前无法评估", missing, null);
    }
    double worst = gcsWindow.stream().mapToDouble(o -> o.value).min().orElse(15);
    int sofa = gcsScore(worst);
    var latestGcs = gcsWindow.get(gcsWindow.size() - 1);
    boolean freshLatest = !latestGcs.eventTime.isBefore(now.minus(Duration.ofHours(6)));
    if (sofa >= 1) return organ("review_required", sofa,
        "24h最低GCS对应SOFA神经" + sofa + "分，需结合镇静与基线复核", missing, null);
    if (freshLatest && latestGcs.value == 15) return organ("no_observed_trigger", sofa,
        "GCS已评估且未触发；不能据此排除神经功能障碍", missing, null);
    missing.add("6h内GCS");
    return organ("unknown", sofa, "末次GCS超过6h，当前意识状态待复评", missing, null);
  }

  private static int gcsScore(double gcs) {
    return gcs >= 15 ? 0 : gcs >= 13 ? 1 : gcs >= 10 ? 2 : gcs >= 6 ? 3 : 4;
  }

  /** SOFA summary: total/delta only when all six organs scored; baseline 0 is an assumption. */
  static Map<String, Object> sofaSummary(Map<String, Map<String, Object>> organs) {
    var out = new LinkedHashMap<String, Object>();
    int scored = 0, partial = 0;
    var missingOrgans = new ArrayList<String>();
    for (var e : organs.entrySet()) {
      Object score = e.getValue().get("sofaScore");
      if (score instanceof Number) { scored++; partial += ((Number) score).intValue(); }
      else missingOrgans.add(e.getKey());
    }
    boolean complete = scored == organs.size();
    out.put("version", VERSION);
    out.put("basis", "SOFA classic（Vincent 1996 / Sepsis-3 Table 1），24h最差值；未使用SOFA-2计分");
    out.put("scoredOrgans", scored);
    out.put("missingOrgans", missingOrgans);
    out.put("partialTotal", partial);
    out.put("total", complete ? partial : null);
    out.put("complete", complete);
    out.put("baselineAssumption", "基线假定0（无既存器官功能障碍记录时Sepsis-3假定，须临床核对）");
    out.put("deltaFromAssumedBaseline", complete ? partial : null);
    out.put("detail", complete
        ? "SOFA总分" + partial + "（基线假定0，ΔSOFA=" + partial + "）；是否脓毒症需结合感染证据临床判定"
        : "SOFA不完整：已计分" + scored + "/6，缺失器官不计0分，总分与ΔSOFA暂不计算");
    return out;
  }
}
