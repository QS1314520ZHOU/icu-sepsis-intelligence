package org.icu.sepsis.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import java.time.*;
import java.util.*;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.icu.sepsis.domain.Domain.Observation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

/**
 * M2 read-layer provenance: configurable collections, explicit per-source status,
 * excluded future/invalid-time counts. Synthetic documents only; no source connection.
 * NOT RUN in the authoring environment (no JDK/Maven); run with {@code mvn test}.
 */
class SourceReadLayerTest {
  final MongoTemplate sc = mock(MongoTemplate.class), dc = mock(MongoTemplate.class);
  final Instant now = Instant.parse("2026-10-28T08:00:00Z");
  final String id = "aaaaaaaaaaaaaaaaaaaaaaaa";
  Document patient;

  @BeforeEach
  void setup() {
    patient =
        new Document("_id", new ObjectId(id))
            .append("mrn", "SYNTHETIC_STAY")
            .append("hisPid", "SYNTHETIC_HIS")
            .append("icuAdmissionTime", Date.from(now.minusSeconds(3600)));
    when(sc.findOne(any(Query.class), eq(Document.class), anyString())).thenAnswer(a -> patient);
    when(sc.find(any(Query.class), eq(Document.class), anyString())).thenReturn(List.of());
    when(dc.find(any(Query.class), eq(Document.class), anyString())).thenReturn(List.of());
    when(sc.collectionExists(anyString())).thenReturn(true);
    when(dc.collectionExists(anyString())).thenReturn(true);
    stubEmptyCollections();
    stubHisPid();
  }

  @SuppressWarnings("unchecked")
  void stubEmptyCollections() {
    MongoCollection<Document> collection = mock(MongoCollection.class);
    FindIterable<Document> iterable = mock(FindIterable.class);
    when(collection.find(any(Document.class))).thenReturn(iterable);
    when(iterable.projection(any(Document.class))).thenReturn(iterable);
    when(iterable.sort(any(Document.class))).thenReturn(iterable);
    when(iterable.limit(anyInt())).thenReturn(iterable);
    @SuppressWarnings("unchecked")
    MongoCursor<Document> cursor = mock(MongoCursor.class);
    when(cursor.hasNext()).thenReturn(false);
    when(iterable.iterator()).thenReturn(cursor);
    when(iterable.first()).thenReturn(new Document("hisPid", "SYNTHETIC_HIS"));
    when(sc.getCollection(anyString())).thenReturn(collection);
  }

  void stubHisPid() {
    // hisPidOf reads through getCollection(patient).find(...).projection(...).first()
    // already stubbed above to return the synthetic HIS key.
  }

  SmartCareSourceReader reader() {
    return new SmartCareSourceReader(sc, dc);
  }

  ClinicalDataResult result(SmartCareSourceReader r) {
    return r.observationsResult(
        id, SmartCareSourceReader.encounterIdOf(patient), "SYNTHETIC_DEPT",
        now.minusSeconds(7200), now);
  }

  Map<String, Object> source(ClinicalDataResult r, String name) {
    return r.sources.stream()
        .filter(s -> name.equals(s.get("source")))
        .findFirst()
        .orElseThrow(() -> new AssertionError("missing source entry " + name));
  }

  @Test
  void collectionDefaultsAreAuditConfirmedNames() {
    SourceCollections c = SourceCollections.defaults();
    assertEquals("patient", c.patient);
    assertEquals("bedside", c.bedside);
    assertEquals("score", c.score);
    assertEquals("bGATemp", c.bloodGas);
    assertEquals("configParam", c.parameterDictionary);
    assertEquals(
        List.of("VI_ICU_EXAM_ITEM", "VI_ICU_EXAM_ITEM_20261116"), c.labDetailCollections);
  }

  @Test
  void blankCollectionOverrideFailsFastInsteadOfGuessing() {
    IllegalStateException e =
        assertThrows(
            IllegalStateException.class,
            () ->
                new SourceCollections(
                    "patient", " ", "score", "bGATemp", "configParam", "nurseRecords",
                    "tubeExe", "VI_ICU_EXAM_ITEM"));
    assertTrue(e.getMessage().contains("app.source.collections.bedside"));
    assertThrows(
        IllegalStateException.class,
        () ->
            new SourceCollections(
                "patient", "bedside", "score", "bGATemp", "configParam", "nurseRecords",
                "tubeExe", " , "));
    assertEquals(
        List.of("A", "B"), SourceCollections.parseLabDetailCollections(" A ,B,A,"));
  }

  @Test
  void sourceConfigValidationNamesMissingEnvVars() {
    assertTrue(
        assertThrows(
                IllegalStateException.class,
                () -> SourceMongoConfig.validateSourceConfig("bogus", "", ""))
            .getMessage()
            .contains("CLINICAL_SOURCE_MODE"));
    assertTrue(
        assertThrows(
                IllegalStateException.class,
                () -> SourceMongoConfig.validateSourceConfig("smartcare", "", "mongodb://h/DataCenter"))
            .getMessage()
            .contains("SMARTCARE_MONGO_URI"));
    assertTrue(
        assertThrows(
                IllegalStateException.class,
                () -> SourceMongoConfig.validateSourceConfig("smartcare", "mongodb://h/SmartCare", " "))
            .getMessage()
            .contains("DATACENTER_MONGO_URI"));
    SourceMongoConfig.validateSourceConfig("demo", "", "");
    SourceMongoConfig.validateSourceConfig(
        "smartcare", "mongodb://h/SmartCare", "mongodb://h/DataCenter");
  }

  @Test
  void customCollectionNamesAreUsedForReads() {
    SourceCollections custom =
        new SourceCollections(
            "p2", "bed2", "score2", "gas2", "dict2", "nurse2", "tube2", "LAB2");
    SmartCareSourceReader r = new SmartCareSourceReader(sc, dc, custom);
    ClinicalDataResult out = result(r);
    verify(sc).find(any(Query.class), eq(Document.class), eq("bed2"));
    verify(sc).find(any(Query.class), eq(Document.class), eq("score2"));
    verify(dc, atLeastOnce()).find(any(Query.class), eq(Document.class), eq("LAB2"));
    assertEquals("bed2", source(out, "SmartCare.bedside").get("collection"));
    assertEquals("ok", source(out, "SmartCare.bedside").get("status"));
  }

  @Test
  void missingCollectionIsExplicitNotEmpty() {
    when(sc.collectionExists("score")).thenReturn(false);
    ClinicalDataResult out = result(reader());
    assertEquals("collection_missing", source(out, "SmartCare.score").get("status"));
    assertEquals("score", source(out, "SmartCare.score").get("missingCollection"));
    assertEquals("ok", source(out, "SmartCare.bedside").get("status"));
  }

  @Test
  void failedLabSourceIsUnavailableWhileOtherSourcesStillReturn() {
    when(dc.find(any(Query.class), eq(Document.class), anyString()))
        .thenAnswer(
            a -> {
              Document q = ((Query) a.getArgument(0)).getQueryObject();
              Object itemCode = q.get("itemCode");
              boolean lactate =
                  itemCode instanceof java.util.regex.Pattern
                      || (itemCode instanceof Document
                          && ((Document) itemCode).containsKey("$regex"));
              if (!lactate) throw new IllegalStateException("synthetic lab failure");
              return List.of();
            });
    Document bed =
        new Document("_id", new ObjectId())
            .append("code", "param_HR")
            .append("strVal", "90")
            .append("valid", true)
            .append("time", Date.from(now.minusSeconds(60)));
    when(sc.find(any(Query.class), eq(Document.class), eq("bedside"))).thenReturn(List.of(bed));
    ClinicalDataResult out = result(reader());
    assertEquals("unavailable", source(out, "DataCenter.lab").get("status"));
    assertEquals("ok", source(out, "DataCenter.labLactate").get("status"));
    assertEquals(1, out.items.size());
    assertEquals("HR", out.items.get(0).parameterCode);
    assertEquals(now.minusSeconds(60), out.latestEventTime);
  }

  @Test
  void excludedFutureAndInvalidTimesAreCountedNotDroppedSilently() {
    when(sc.count(any(Query.class), anyString()))
        .thenAnswer(
            a -> {
              Document q = ((Query) a.getArgument(0)).getQueryObject();
              Document time = (Document) q.get("time");
              if (time.containsKey("$gt")) return 3L;
              if (time.containsKey("$not")) return 2L;
              return 0L;
            });
    when(dc.count(any(Query.class), anyString()))
        .thenAnswer(
            a -> {
              Document q = ((Query) a.getArgument(0)).getQueryObject();
              Document time = (Document) q.get("authTime");
              if (time.containsKey("$gt")) return 1L;
              if (time.containsKey("$not")) return 4L;
              return 0L;
            });
    ClinicalDataResult out = result(reader());
    // bedside future 3 + score future 3 + labs future 1x2 collections
    assertEquals(Long.valueOf(8), out.excludedFutureTimeCount);
    // bedside invalid 2 + score invalid 2 + labs invalid 4x2 collections
    assertEquals(Long.valueOf(12), out.excludedInvalidTimeCount);
  }

  @Test
  void uncountableExcludedTimesAreNullNeverZero() {
    when(sc.count(any(Query.class), anyString()))
        .thenThrow(new IllegalStateException("synthetic count failure"));
    ClinicalDataResult out = result(reader());
    assertNull(out.excludedFutureTimeCount);
    assertNull(out.excludedInvalidTimeCount);
  }

  @Test
  void scoreTotalFallsBackToAuditConfirmedSubObjects() {
    assertEquals(
        13d,
        SmartCareSourceReader.scoreTotal(
            new Document("gcsScore", new Document("score", 13)), "gcsScore"));
    assertEquals(
        7d,
        SmartCareSourceReader.scoreTotal(
            new Document("sofa", new Document("totalScore", 7)), "sofa"));
    assertEquals(
        22d,
        SmartCareSourceReader.scoreTotal(
            new Document("total", 22).append("apacheII", new Document("totalScore", 30)),
            "apacheII"));
    assertNull(SmartCareSourceReader.scoreTotal(new Document(), "sofa"));
    assertNull(
        SmartCareSourceReader.scoreTotal(
            new Document("sofa", new Document("huXi", 2)), "sofa"));
  }

  @Test
  void urineValueKeepsUnconfirmedBucketLabel() {
    Document urine =
        new Document("_id", new ObjectId())
            .append("code", "param_niaoLiang")
            .append("strVal", "120")
            .append("valid", true)
            .append("time", Date.from(now.minusSeconds(60)));
    when(sc.find(any(Query.class), eq(Document.class), eq("bedside")))
        .thenReturn(List.of(urine));
    List<Observation> rows =
        reader()
            .observations(
                id, SmartCareSourceReader.encounterIdOf(patient), "SYNTHETIC_DEPT",
                now.minusSeconds(7200), now);
    Observation o = rows.get(0);
    assertEquals("URINE_OUTPUT", o.parameterCode);
    assertEquals(120d, o.value);
    assertEquals("ml", o.unit);
    assertTrue(o.qualityNote.contains("待本地确认"));
  }

  @Test
  void demoResultIsLabelledDemoStore() {
    ClinicalDataResult out = ClinicalDataResult.demo(List.of());
    assertEquals("demo_store", out.sources.get(0).get("status"));
    assertEquals("sepsis_clinical_observation", out.sources.get(0).get("collection"));
    assertNull(out.excludedFutureTimeCount);
    assertNull(out.latestEventTime);
  }
}
