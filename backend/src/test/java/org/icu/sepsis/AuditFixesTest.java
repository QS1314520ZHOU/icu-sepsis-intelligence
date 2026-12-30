package org.icu.sepsis;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.bson.Document;
import org.icu.sepsis.api.ApiException;
import org.icu.sepsis.api.LogMask;
import org.icu.sepsis.application.Store;
import org.icu.sepsis.domain.Domain.Patient;
import org.icu.sepsis.embed.EmbedAccess;
import org.icu.sepsis.embed.HostTicketVerifier;
import org.icu.sepsis.integration.ReadOnlyMongoTemplate;
import org.icu.sepsis.integration.SourceMongoConfig;
import org.icu.sepsis.quality.Icu05BoardService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Regression tests for the security audit fixes (host ticket, read-only source, scope, logs). */
class AuditFixesTest {
  private static final String SECRET = "test-secret-at-least-32-characters-long";
  private static final String PID = "0123456789abcdef01234567";

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  private String ticket(String role, String patientId, long exp) throws Exception {
    String payload =
        new ObjectMapper()
            .writeValueAsString(
                Map.of(
                    "patientId", patientId,
                    "role", role,
                    "sub", "dr-9",
                    "origin", "https://host.example",
                    "exp", exp));
    String part =
        Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    String sig =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(mac.doFinal(part.getBytes(StandardCharsets.UTF_8)));
    return part + "." + sig;
  }

  @Test
  void noSecretRefusesDoctorAndQualityOutsideDemo() {
    HostTicketVerifier v = new HostTicketVerifier("", false);
    assertThrows(ApiException.class, () -> v.resolve(null, "doctor", PID, "https://host.example"));
    assertThrows(ApiException.class, () -> v.resolve(null, "quality", PID, "https://host.example"));
    var nurse = v.resolve(null, "nurse", PID, "https://host.example");
    assertEquals("NURSE", nurse.role);
    assertFalse(nurse.verified);
    // account hint is not a role: unknown hints also fall back to nurse
    assertEquals("NURSE", v.resolve(null, "whatever", PID, "https://host.example").role);
  }

  @Test
  void signedTicketRoleWinsOverAccountHint() throws Exception {
    HostTicketVerifier v = new HostTicketVerifier(SECRET, false);
    long exp = Instant.now().getEpochSecond() + 300;
    var verified = v.resolve(ticket("nurse", PID, exp), "doctor", PID, "https://host.example");
    assertEquals("NURSE", verified.role);
    assertEquals("dr-9", verified.subject);
    assertTrue(verified.verified);
  }

  @Test
  void forgedExpiredAndMismatchedTicketsRejected() throws Exception {
    HostTicketVerifier v = new HostTicketVerifier(SECRET, false);
    long exp = Instant.now().getEpochSecond() + 300;
    assertThrows(
        ApiException.class, () -> v.resolve("aaa.bbb", "doctor", PID, "https://host.example"));
    assertThrows(
        ApiException.class,
        () -> v.resolve(ticket("doctor", PID, exp - 600), "doctor", PID, "https://host.example"));
    assertThrows(
        ApiException.class,
        () ->
            v.resolve(
                ticket("doctor", "aaaaaaaaaaaaaaaaaaaaaaaa", exp),
                "doctor",
                PID,
                "https://host.example"));
    assertThrows(
        ApiException.class,
        () -> v.resolve(ticket("doctor", PID, exp), "doctor", PID, "https://evil.example"));
    assertThrows(ApiException.class, () -> v.resolve(null, "doctor", PID, "https://host.example"));
  }

  @Test
  void readOnlyPrivilegesAcceptedWritePrivilegesRefused() {
    Document read =
        new Document(
            "authInfo",
            new Document(
                "authenticatedUserPrivileges",
                List.of(
                    new Document("resource", new Document("db", "SmartCare"))
                        .append("actions", List.of("find", "listCollections", "listIndexes")))));
    SourceMongoConfig.assertReadOnlyPrivileges("SmartCare", read);
    Document write =
        new Document(
            "authInfo",
            new Document(
                "authenticatedUserPrivileges",
                List.of(
                    new Document("resource", new Document("db", "SmartCare"))
                        .append("actions", List.of("find", "insert")))));
    IllegalStateException refused =
        assertThrows(
            IllegalStateException.class,
            () -> SourceMongoConfig.assertReadOnlyPrivileges("SmartCare", write));
    assertTrue(refused.getMessage().contains("SOURCE_REQUIRE_READ_ONLY_ACCOUNT=false"));
    assertThrows(
        IllegalStateException.class,
        () -> SourceMongoConfig.assertReadOnlyPrivileges("SmartCare", new Document()));
  }

  @Test
  void readOnlyTemplateBlocksWritesWithoutTouchingServer() {
    // No server is contacted: write methods throw before any driver call.
    com.mongodb.client.MongoClient client =
        com.mongodb.client.MongoClients.create("mongodb://127.0.0.1:27017/SmartCare");
    try {
      ReadOnlyMongoTemplate template = new ReadOnlyMongoTemplate(client, "SmartCare", "SmartCare");
      assertThrows(UnsupportedOperationException.class, () -> template.insert(new Document()));
      assertThrows(
          UnsupportedOperationException.class,
          () -> template.getCollection("patient").insertOne(new Document()));
      assertThrows(
          UnsupportedOperationException.class,
          () -> template.getDb().createCollection("x"));
      assertThrows(
          UnsupportedOperationException.class,
          () -> template.getDb().runCommand(new Document("dropDatabase", 1)));
      // Callback/factory access and $out/$merge aggregation are write bypasses.
      assertThrows(UnsupportedOperationException.class, () -> template.execute(db -> null));
      assertThrows(
          UnsupportedOperationException.class,
          () -> template.execute("patient", c -> null));
      assertThrows(UnsupportedOperationException.class, template::getMongoDatabaseFactory);
      assertThrows(
          UnsupportedOperationException.class,
          () -> template.getCollection("patient")
              .aggregate(List.of(new Document("$out", "evil"))));
      assertThrows(
          UnsupportedOperationException.class,
          () -> template.aggregate(
              org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation(
                  org.springframework.data.mongodb.core.aggregation.Aggregation.out("evil")),
              "patient", Document.class));
    } finally {
      client.close();
    }
  }

  @Test
  void authorizeChecksDepartmentAndHidesOutOfScopeAs404() {
    Store store = new Store(null, "DEPT-A", new ObjectMapper());
    Patient p = new Patient();
    p.id = PID;
    p.patientId = PID;
    p.encounterId = "stay-1";
    p.department = "DEPT-B";
    EmbedAccess.Grant g = new EmbedAccess.Grant();
    g.username = "host";
    g.patientId = PID;
    g.encounterId = "stay-1";
    g.department = "DEPT-A"; // grant department differs from record department
    var auth =
        new UsernamePasswordAuthenticationToken(
            "host", null, List.of(new SimpleGrantedAuthority("ROLE_DOCTOR")));
    auth.setDetails(g);
    SecurityContextHolder.getContext().setAuthentication(auth);
    ApiException e = assertThrows(ApiException.class, () -> store.authorize(p));
    assertEquals(404, e.status.value());
    // matching department + patient passes; null encounter on grant does not NPE
    p.department = "DEPT-A";
    store.authorize(p);
    g.encounterId = null;
    assertThrows(ApiException.class, () -> store.authorize(p));
    // department scope: patient-scoped unverified grant is denied, no config fallback
    g.encounterId = "stay-1";
    g.departmentReadAllowed = false;
    assertThrows(ApiException.class, store::departmentScope);
    g.department = null;
    g.departmentReadAllowed = true;
    assertThrows(ApiException.class, store::departmentScope);
  }

  @Test
  void boardCacheDeepCopyIsolation() {
    Map<String, Object> original =
        new java.util.LinkedHashMap<>(Map.of("windows", List.of(new java.util.LinkedHashMap<>(Map.of("state", "met")))));
    Map<String, Object> copy = Icu05BoardService.deepCopy(original);
    @SuppressWarnings("unchecked")
    Map<String, Object> copiedWindow =
        (Map<String, Object>) ((List<?>) copy.get("windows")).get(0);
    copiedWindow.put("state", "not_met");
    @SuppressWarnings("unchecked")
    Map<String, Object> originalWindow =
        (Map<String, Object>) ((List<?>) original.get("windows")).get(0);
    assertEquals("met", originalWindow.get("state"));
  }

  @Test
  void logMaskHidesIdentifiers() {
    assertFalse(LogMask.id(PID).contains(PID));
    assertFalse(LogMask.user("dr-zhang").contains("zhang"));
    assertEquals(LogMask.id(PID), LogMask.id(PID));
  }
}
