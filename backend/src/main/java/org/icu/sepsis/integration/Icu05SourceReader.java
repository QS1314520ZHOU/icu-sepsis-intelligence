package org.icu.sepsis.integration;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.bson.Document;
import com.mongodb.client.FindIterable;
import org.bson.types.ObjectId;
import org.icu.sepsis.api.ApiException;
import org.icu.sepsis.sepsis.Icu05Rules;
import org.icu.sepsis.sepsis.Icu05Rules.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Read-only evidence collection for ICU-05 (director rule set). Only find() is used; nothing is written
 * to SmartCare / DataCenter. Each source failure is recorded so the affected items become null, never false.
 *
 * <p>Linkage (same as icu-quality-dashboard): SmartCare patient._id hex → bedside/score/drugExe.pid;
 * patient.mrn → bGATemp.mrn; patient.hisPid → DataCenter.VI_ICU_ZYYZ.pid.
 */
@Component
@ConditionalOnProperty(name = "app.source.mode", havingValue = "smartcare")
public class Icu05SourceReader {
  private static final Pattern OBJECT_ID = Pattern.compile("^[a-fA-F0-9]{24}$");
  private static final Duration CACHE_TTL = Duration.ofMinutes(30);
  private final MongoTemplate smartcare;
  private final MongoTemplate dataCenter;
  private final SmartCareSourceReader patients;
  private final List<String> bloodCultureKeywords;
  private final String cultureTimeField;
  @Value("${app.icu05.k1-selection:maximum}")
  private String k1Selection = "maximum";
  private volatile Set<String> vasoDict = null, abxDict = null;
  private volatile Instant dictLoaded = Instant.EPOCH;

  public Icu05SourceReader(
      @Qualifier("smartcareMongoTemplate") MongoTemplate smartcare,
      @Qualifier("dataCenterMongoTemplate") MongoTemplate dataCenter,
      SmartCareSourceReader patients,
      @Value("${app.icu05.blood-culture-keywords:血培养}") String bloodCultureKeywords,
      @Value("${app.icu05.culture-time-field:reviewTime}") String cultureTimeField) {
    this.smartcare = smartcare;
    this.dataCenter = dataCenter;
    this.patients = patients;
    List<String> kw = new ArrayList<>();
    for (String k : bloodCultureKeywords.split("[,，|]")) if (!k.isBlank()) kw.add(k.trim());
    this.bloodCultureKeywords = kw.isEmpty() ? List.of("血培养") : List.copyOf(kw);
    this.cultureTimeField = "orderTime".equals(cultureTimeField) ? "orderTime" : "reviewTime";
  }

  public Evidence collect(String hostPatientId, String encounterId, Instant asOf) {
    return collect(hostPatientId, encounterId, asOf, Duration.ofHours(6), false);
  }

  /** @param after how far after T0 to read (bedside ICU-05 uses 6h; research export uses 24h+). */
  public Evidence collect(String hostPatientId, String encounterId, Instant asOf, Duration after, boolean withHeartRate) {
    if (hostPatientId == null || !OBJECT_ID.matcher(hostPatientId).matches())
      throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PATIENT_ID", "患者 id 需为 24 位十六进制");
    Document p = smartcare.getCollection("patient").find(new Document("_id", new ObjectId(hostPatientId)))
        .projection(new Document("mrn", 1).append("hisPid", 1).append("hospitalTime", 1).append("icuAdmissionTime", 1)
            .append("admissionTime", 1).append("admissionType", 1).append("weight", 1)).first();
    if (p == null) throw ApiException.notFound();
    if (encounterId != null && !SmartCareSourceReader.encounterIdOf(p).equals(encounterId))
      throw ApiException.conflict("住院上下文已变化，请重新选择患者。");
    Evidence e = new Evidence(); e.k1Selection = k1Selection;
    // K1 window is applied below once T0 is known (Icu05Rules.applyK1Window): the K1-specific
    // T0-2h..T0+1h window from the quality original spec section 3.3, not the general gate window.
    e.asOf = asOf;
    e.bloodCultureKeywords = bloodCultureKeywords;
    e.cultureTimeField = cultureTimeField;
    e.icuAdmission = toInstant(p.get("icuAdmissionTime"));
    e.hospitalAdmission = toInstant(p.get("admissionTime"));
    e.admissionType = p.getString("admissionType");
    // Adult weight for the 30 ml/kg fluid target: patient.weight is a string in kg
    // (field audit: non-empty ~19%, no unit field, no update time). Bedside
    // param_体重 has no adult data and is NOT used here.
    e.weightKg = weightKg(p.get("weight"));
    String mrn = p.getString("mrn"), hisPid = p.getString("hisPid");
    try { e.diagnosisText = patients.diagnosisText(hostPatientId); } catch (RuntimeException ex) { e.failed.add("diagnosis"); }
    // ---- T0 = first VI_ICU_ZYYZ order after ICU admission ----
    if (e.icuAdmission == null || blank(hisPid)) return e;
    try {
      Document first = dataCenter.getCollection("VI_ICU_ZYYZ")
          .find(new Document("pid", hisPid).append("orderTime", new Document("$gte", Date.from(e.icuAdmission)).append("$lte", Date.from(asOf))))
          .projection(new Document("orderTime", 1).append("orderName", 1)).sort(new Document("orderTime", 1)).limit(1).first();
      if (first != null) { e.t0 = toInstant(first.get("orderTime")); e.t0OrderName = first.getString("orderName"); e.t0SourceId = "DataCenter.VI_ICU_ZYYZ:" + first.get("_id"); }
    } catch (RuntimeException ex) { e.failed.add("VI_ICU_ZYYZ"); return e; }
    if (e.t0 == null) return e;
    // Production path: pass the confirmed K1 window into evaluation. The lactate read range below
    // (T0-24h..T0+after) fully covers T0-2h..T0+1h, so no extra query is needed.
    Icu05Rules.applyK1Window(e);
    Instant from = e.t0.minus(Duration.ofHours(24)), to = e.t0.plus(after);
    if (to.isAfter(asOf)) to = asOf;
    Date dFrom = Date.from(from), dTo = Date.from(to);
    loadDictionaries(e);
    readBloodGas(e, mrn, hisPid, dFrom, dTo);
    readGcs(e, hostPatientId, dFrom, dTo);
    readMap(e, hostPatientId, dFrom, dTo);
    if (withHeartRate) readHeartRate(e, hostPatientId, dFrom, dTo);
    readDrugs(e, hostPatientId, dFrom, dTo);
    readFluidIntake(e, hostPatientId, Date.from(e.t0), dTo);
    readCultures(e, hisPid, dFrom, dTo);
    return e;
  }

  /** Independent of T0: bounded read-only medication execution history for the timeline. */
  public Evidence timelineDrugs(String pid, String encounterId, String department, Instant from, Instant asOf) {
    var patient = patients.loadPatient(pid);
    if (patient == null || !Objects.equals(patient.encounterId, encounterId) || !Objects.equals(patient.department, department))
      throw ApiException.conflict("住院上下文已变化，请重新选择患者。");
    Evidence e = new Evidence(); e.asOf = asOf;
    Instant lookback = from.minus(Duration.ofDays(30));
    if (patient.admittedAt != null && patient.admittedAt.isAfter(lookback)) lookback = patient.admittedAt;
    readDrugs(e, pid, Date.from(lookback), Date.from(asOf));
    return e;
  }

  private void readBloodGas(Evidence e, String mrn, String hisPid, Date from, Date to) {
    // Primary: SmartCare.bGATemp by mrn (director rule).
    if (!blank(mrn)) {
      try {
        Set<String> seen = new HashSet<>();
        Document match =
            new Document("code", new Document("$in", List.of("param_bg_Lac", "param_bg_P/Fratio")))
                .append("valid", "valid")
                .append("time", new Document("$gte", from).append("$lte", to));
        for (Document d : bounded(smartcare
                .getCollection("bGATemp")
                .find(new Document("mrn", mrn).append("bedsides", new Document("$elemMatch", match)))
                .projection(new Document("bedsides", 1))
                ,500,e,"bGATemp")) {
          Object raw = d.get("bedsides");
          if (!(raw instanceof List)) continue;
          for (Object o : (List<?>) raw) {
            if (!(o instanceof Document)) continue;
            Document b = (Document) o;
            String code = b.getString("code");
            if (!"valid".equals(b.get("valid"))) continue;
            Instant t = toInstant(b.get("time"));
            Double v = SmartCareSourceReader.bloodGasNumber(b);

            if (t == null || v == null || t.isBefore(from.toInstant()) || t.isAfter(to.toInstant()))
              continue;
            String key = code + "|" + t + "|" + v;
            if (!seen.add(key)) continue;
            Point pt = new Point(t, v, null, "SmartCare.bGATemp:" + d.get("_id"));
            pt.rawValue = num(b.get("fVal")) != null ? b.get("fVal") : b.get("strVal");
            pt.timeMeaning = "血气记录时间（采样或结果时间类型未确认）";
            if ("param_bg_Lac".equals(code)) {
              pt.rawUnit = b.get("unit") == null ? patients.bloodGasUnit(b,code) : String.valueOf(b.get("unit"));
              pt.lactateUnitKnown = confirmedLactateUnit(pt.rawUnit); e.lactate.add(pt);
            }
            else if ("param_bg_P/Fratio".equals(code)) e.pf.add(pt);
          }
        }
      } catch (RuntimeException ex) {
        e.failed.add("bGATemp");
      }
    }
    // Secondary lactate only: DataCenter EXAM_ITEM by hisPid, and only when bGATemp gave no lactate
    // (authTime = report time, later than sampling, so the two are not mixed). itemCode LAC/LAC1 only (no LDH).
    if (!blank(hisPid) && e.lactate.isEmpty()) {
      try {
        for (String collection : List.of("VI_ICU_EXAM_ITEM", "VI_ICU_EXAM_ITEM_20261116"))
        for (Document d : bounded(dataCenter
                .getCollection(collection)
                .find(
                    new Document("hisPid", hisPid)
                        .append("itemCode", new Document("$regex", "^(LAC|LAC[0-9]+)$"))
                        .append("authTime", new Document("$gte", from).append("$lte", to)))
                .projection(
                    new Document("itemCode", 1)
                        .append("result", 1)
                        .append("unit", 1)
                        .append("authTime", 1)
                        .append("_id", 1))
                ,400,e,collection+".lactate")) {
          Double v = num(d.get("result"));
          Instant t = toInstant(d.get("authTime"));
          if (v == null || t == null) continue;
          boolean dup =
              e.lactate.stream()
                  .anyMatch(
                      p ->
                          Math.abs(p.value - v) < 1e-9
                              && Math.abs(Duration.between(p.time, t).toSeconds()) < 60);
          if (dup) continue;
          Point point = new Point(t, v, "LAB_REPORT_TIME", "DataCenter."+collection+":" + d.get("_id"));
          point.rawValue = d.get("result"); point.rawUnit = d.get("unit") == null ? null : String.valueOf(d.get("unit"));
          point.timeMeaning = "结果时间（authTime，非采样时间）";
          point.lactateUnitKnown = confirmedLactateUnit(point.rawUnit);
          e.lactate.add(point);
        }
      } catch (RuntimeException ex) {
        e.failed.add("VI_ICU_EXAM_ITEM.lactate");
      }
    }
  }

  private void readGcs(Evidence e, String pid, Date from, Date to) {
    try {
      for (Document d : bounded(smartcare.getCollection("score").find(new Document("pid", pid).append("scoreType", "gcsScore").append("valid", true)
          .append("time", new Document("$gte", from).append("$lte", to))).projection(new Document("total", 1).append("time", 1)),300,e,"score")) {
        Double v = num(d.get("total")); Instant t = toInstant(d.get("time"));
        if (v != null && t != null) e.gcs.add(new Point(t, v, null, "SmartCare.score:" + d.get("_id")));
      }
      if (!e.gcs.isEmpty()) return;
      // Fallback: bedside GCS observation, numeric or E?V?M? text.
      for (Document d : bounded(smartcare.getCollection("bedside").find(new Document("pid", pid).append("code", "param_score_gcs_obs").append("valid", true)
          .append("time", new Document("$gte", from).append("$lte", to))).projection(new Document("strVal", 1).append("time", 1)),300,e,"score")) {
        Double v = gcsValue(d.get("strVal")); Instant t = toInstant(d.get("time"));
        if (v != null && t != null) e.gcs.add(new Point(t, v, null, "SmartCare.bedside:" + d.get("_id")));
      }
    } catch (RuntimeException ex) { e.failed.add("score"); }
  }

  static Double gcsValue(Object raw) {
    if (raw == null) return null;
    String s = String.valueOf(raw).trim();
    Double n = num(s);
    if (n != null) return n;
    java.util.regex.Matcher m = Pattern.compile("(?i)E\\s*(\\d)\\s*V\\s*(\\d|T)\\s*M\\s*(\\d)").matcher(s);
    if (!m.find() || "T".equalsIgnoreCase(m.group(2))) return null;
    return (double) (Integer.parseInt(m.group(1)) + Integer.parseInt(m.group(2)) + Integer.parseInt(m.group(3)));
  }

  private void readMap(Evidence e, String pid, Date from, Date to) {
    try {
      for (Document d : bounded(smartcare.getCollection("bedside").find(new Document("pid", pid).append("code", new Document("$in", List.of("param_nibp_m", "param_ibp_m")))
          .append("valid", true).append("time", new Document("$gte", from).append("$lte", to))).projection(new Document("code", 1).append("strVal", 1).append("time", 1)).sort(new Document("time", 1)),20000,e,"bedside")) {
        Double v = num(d.get("strVal")); Instant t = toInstant(d.get("time"));
        if (v == null || t == null || v <= 0) continue;
        e.map.add(new Point(t, v, "param_ibp_m".equals(d.getString("code")) ? "IBP" : "NIBP", "SmartCare.bedside:" + d.get("_id")));
      }
    } catch (RuntimeException ex) { e.failed.add("bedside"); }
  }

  private void readHeartRate(Evidence e, String pid, Date from, Date to) {
    try {
      for (Document d : bounded(smartcare.getCollection("bedside").find(new Document("pid", pid).append("code", "param_HR").append("valid", true)
          .append("time", new Document("$gte", from).append("$lte", to))).projection(new Document("strVal", 1).append("time", 1))
          .sort(new Document("time", 1)),20000,e,"bedside")) {
        Double v = num(d.get("strVal")); Instant t = toInstant(d.get("time"));
        if (v != null && t != null && v > 0) e.hr.add(new Point(t, v, null, "SmartCare.bedside:" + d.get("_id")));
      }
    } catch (RuntimeException ex) { e.failed.add("bedside"); }
  }

  private void readDrugs(Evidence e, String pid, Date from, Date to) {
    try {
      Document q = new Document("pid", new Document("$in", List.of(pid, new ObjectId(pid)))).append("startTime", new Document("$gte", from).append("$lte", to));
      Set<String> seenDrugExeIds = new HashSet<>();
      for (Document d : bounded(smartcare.getCollection("drugExe").find(q)
          .projection(new Document("startTime", 1).append("drugList", 1).append("drugActionList", 1).append("liquidAmountUnit", 1)),2000,e,"drugExe")) {
        // The same execution record must never be counted twice.
        Object docId = d.get("_id");
        if (docId != null && !seenDrugExeIds.add(String.valueOf(docId))) continue;
        Drug drug = new Drug();
        drug.start = toInstant(d.get("startTime"));
        drug.sourceId = "SmartCare.drugExe:" + d.get("_id");
        if (drug.start == null) continue;
        Object list = d.get("drugList");
        // 父级 liquidAmountUnit 作默认容量单位（本院常见 ml）；子项 liquidUnit 缺省时视为已知 ml
        String parentUnit = d.getString("liquidAmountUnit");
        boolean parentUnitMl = parentUnit != null && "ml".equalsIgnoreCase(parentUnit.trim());
        if (list instanceof List) for (Object o : (List<?>) list) {
          if (!(o instanceof Document)) continue;
          Document it = (Document) o;
          // liquidAmount is the nominal bag volume only; drugExe carries no actual-infused
          // volume field (field audit: full key scan, liquidExe always empty), so
          // actualInfusedMl deliberately stays null. Bundle fluid amount comes from the
          // hourly nursing IV intake (readFluidIntake); drugExe is detail/route evidence
          // and is never summed with intake (no shared key, would double-count).
          DrugItem item = new DrugItem(it.getString("name"), num(it.get("liquidAmount")));
          item.actualInfusedMl = null;
          Object unit = it.get("liquidUnit");
          if (unit == null && !parentUnitMl) item.liquidUnitKnown = false;
          else if (unit != null && !String.valueOf(unit).isBlank() && !String.valueOf(unit).trim().equalsIgnoreCase("ml"))
            item.liquidUnitKnown = false;
          drug.items.add(item);
        }
        Object acts = d.get("drugActionList");
        if (acts instanceof List) for (Object o : (List<?>) acts) {
          if (!(o instanceof Document)) continue;
          Document a = (Document) o;
          Object act = a.get("action") != null ? a.get("action") : a.get("type");
          drug.actions.add(new Action(toInstant(a.get("time")), act == null ? null : String.valueOf(act)));
        }
        e.drugs.add(drug);
      }
    } catch (RuntimeException ex) { e.failed.add("drugExe"); }
  }

  /**
   * Hourly nursing intake buckets (护理出入量): bedside param_YaoYeti_in_hour (IV,
   * 含泵入药物液体) is the Bundle fluid amount source; param_YaoShuXue_in_hour (输血)
   * and param_YaoStomach_in_hour (胃肠) are read as reference amounts only and never
   * counted as resuscitation fluid. Field audit facts: pid is a 24-hex string
   * ($in [hex, ObjectId] for compatibility), time is an on-the-hour Date label,
   * fVal preferred with strVal fallback, valid is boolean, unit ml. Buckets are
   * read for label time in (T0, to]; the rules apply the same (T0, window end]
   * attribution. VI_ICU_ZYYZ is the order layer and never participates.
   */
  private void readFluidIntake(Evidence e, String pid, Date afterT0, Date to) {
    try {
      Document q = new Document("pid", new Document("$in", List.of(pid, new ObjectId(pid))))
          .append("code", new Document("$in", List.of(
              "param_YaoYeti_in_hour", "param_YaoShuXue_in_hour", "param_YaoStomach_in_hour")))
          .append("valid", true)
          .append("time", new Document("$gt", afterT0).append("$lte", to));
      for (Document d : bounded(smartcare.getCollection("bedside").find(q)
          .projection(new Document("code", 1).append("time", 1).append("fVal", 1)
              .append("strVal", 1).append("valid", 1))
          .sort(new Document("time", 1)), 1000, e, "fluidIntake")) {
        FluidIntake in = parseFluidIntake(d);
        if (in == null) continue;
        // Duplicates are kept: the rules layer deduplicates identical (kind, time)
        // buckets and treats conflicting values as incomplete. Deduping here would
        // silently pick whichever duplicate the source returned first.
        e.fluidIntake.add(in);
      }
      // Read succeeded (truncation, if any, is already in e.failed): zero buckets
      // now means "read, no record", distinct from "never read".
      e.fluidIntakeAvailable = true;
    } catch (RuntimeException ex) { e.failed.add("fluidIntake"); }
  }

  /** One bedside intake document -> bucket; null when not a valid intake record. */
  static FluidIntake parseFluidIntake(Document d) {
    if (d == null || !Boolean.TRUE.equals(d.get("valid"))) return null;
    String kind = switch (String.valueOf(d.getString("code"))) {
      case "param_YaoYeti_in_hour" -> FluidIntake.IV;
      case "param_YaoShuXue_in_hour" -> FluidIntake.BLOOD;
      case "param_YaoStomach_in_hour" -> FluidIntake.ENTERAL;
      default -> null;
    };
    Instant t = toInstant(d.get("time"));
    if (kind == null || t == null) return null;
    Double ml = num(d.get("fVal"));
    if (ml == null) ml = num(d.get("strVal"));
    return new FluidIntake(t, kind, ml, "SmartCare.bedside:" + d.get("_id"));
  }

  /** patient.weight (string, kg) -> adopted weight; outside 20-250 kg not adopted. */
  static Double weightKg(Object raw) {
    Double v = num(raw);
    return v != null && v >= 20 && v <= 250 ? v : null;
  }

  private void readCultures(Evidence e, String hisPid, Date from, Date to) {
    try {
      for (Document d : bounded(dataCenter.getCollection("VI_ICU_ZYYZ").find(new Document("pid", hisPid)
          .append("orderName", new Document("$regex", Icu05Rules.CULTURE_REGEX)).append("orderTime", new Document("$gte", from).append("$lte", to)))
          .projection(new Document("orderName", 1).append("orderTime", 1).append("reviewTime", 1)),500,e,"VI_ICU_ZYYZ")) {
        e.cultureOrders.add(new Order(d.getString("orderName"), toInstant(d.get("orderTime")), toInstant(d.get("reviewTime")), "DataCenter.VI_ICU_ZYYZ:" + d.get("_id")));
      }
    } catch (RuntimeException ex) { e.failed.add("VI_ICU_ZYYZ"); }
  }

  private void loadDictionaries(Evidence e) {
    if (vasoDict == null || Instant.now().isAfter(dictLoaded.plus(CACHE_TTL))) {
      try {
        Set<String> vaso = new HashSet<>(), abx = new HashSet<>();
        for (Document d : bounded(smartcare.getCollection("configDrug").find(new Document("classification", new Document("$regex", "血管活性|抗菌|抗生素|抗感染")))
            .projection(new Document("name", 1).append("classification", 1)),5000,e,"vasoDictionary")) {
          String name = d.getString("name"), cls = String.valueOf(d.get("classification"));
          if (blank(name)) continue;
          String n = name.trim().toLowerCase(Locale.ROOT);
          if ("血管活性".equals(cls)) vaso.add(n); else abx.add(n);
        }
        if(e.failed.contains("vasoDictionary")) throw new IllegalStateException("dictionary truncated");
        vasoDict = vaso; abxDict = abx; dictLoaded = Instant.now();
      } catch (RuntimeException ex) {
        // Dictionary is supplementary; keyword matching still applies.
        e.failed.add("vasoDictionary");
        if (vasoDict == null) { vasoDict = Set.of(); abxDict = Set.of(); }
        dictLoaded = Instant.EPOCH;
      }
    }
    e.vasoDictionary = vasoDict; e.antibioticDictionary = abxDict;
  }

  /** Read one extra record to distinguish an exact limit from silent truncation. */
  static List<Document> bounded(FindIterable<Document> query,int limit,Evidence e,String source) {
    List<Document> result=new ArrayList<>();
    try (var cursor = query.limit(limit + 1).iterator()) {
      while (cursor.hasNext()) {
        Document d = cursor.next();
        if (result.size() == limit) { e.failed.add(source); e.truncatedSources.add(source); break; }
        result.add(d);
      }
    }
    return result;
  }
  static boolean confirmedLactateUnit(String unit) { return unit != null && "mmol/l".equals(unit.trim().toLowerCase(Locale.ROOT)); }
  private static boolean blank(String s) { return s == null || s.isBlank(); }
  private static Instant toInstant(Object raw) {
    if (raw instanceof Date) return ((Date) raw).toInstant();
    if (raw instanceof Instant) return (Instant) raw;
    return null;
  }
  static Double num(Object raw) {
    if (raw == null) return null;
    if (raw instanceof Number) { double v = ((Number) raw).doubleValue(); return Double.isFinite(v) ? v : null; }
    String s = String.valueOf(raw).trim();
    if (s.isEmpty()) return null;
    try { double v = Double.parseDouble(s); return Double.isFinite(v) ? v : null; } catch (NumberFormatException ex) { return null; }
  }
}
