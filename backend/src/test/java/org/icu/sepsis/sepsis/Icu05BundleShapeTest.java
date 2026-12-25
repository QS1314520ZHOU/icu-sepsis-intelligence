package org.icu.sepsis.sepsis;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.*;
import org.icu.sepsis.domain.Domain.Patient;
import org.icu.sepsis.integration.Icu05SourceReader;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * M14: icu05-bundle response shape (status/statusLabel/ruleVersion/windows) in the
 * unavailable, no-T0 and evaluated paths. Patient-level status is a candidate-screening
 * state; {@code pending_review} belongs to the quality denominator and must not appear
 * here. NOT RUN in the authoring environment (no JDK/Maven); run with {@code mvn test}.
 */
class Icu05BundleShapeTest {
  Instant now = Instant.parse("2026-12-25T08:00:00Z");

  @SuppressWarnings("unchecked")
  <T> ObjectProvider<T> emptyProvider() {
    ObjectProvider<T> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(null);
    return provider;
  }

  Patient patient() {
    Patient p = new Patient();
    p.id = "aaaaaaaaaaaaaaaaaaaaaaaa";
    p.encounterId = "stay";
    p.department = "ICU";
    p.simulated = false;
    return p;
  }

  void assertShape(Map<String, Object> out) {
    assertTrue(out.containsKey("status"));
    assertTrue(out.containsKey("statusLabel"));
    assertEquals(Icu05Rules.RULE_VERSION, out.get("ruleVersion"));
    assertTrue(out.get("windows") instanceof List);
    assertNotEquals("pending_review", out.get("status"));
  }

  @Test
  void unavailablePathKeepsShape() {
    Icu05Service service =
        new Icu05Service(
            emptyProvider(), emptyProvider(), emptyProvider());
    Map<String, Object> out = service.evaluate(patient(), now);
    assertShape(out);
    assertEquals("unavailable", out.get("status"));
    assertEquals(false, out.get("available"));
    assertTrue(((List<?>) out.get("windows")).isEmpty());
  }

  @Test
  void noT0PathKeepsShape() {
    Icu05Rules.Evidence e = new Icu05Rules.Evidence();
    e.asOf = now;
    Map<String, Object> out = Icu05Rules.evaluate(e);
    assertShape(out);
    assertEquals("no_t0", out.get("status"));
    assertTrue(((List<?>) out.get("windows")).isEmpty());
  }

  @Test
  void evaluatedPathHasThreeWindowsWithState() {
    Icu05Rules.Evidence e = new Icu05Rules.Evidence();
    e.asOf = now;
    e.t0 = now.minus(Duration.ofHours(7));
    e.icuAdmission = now.minus(Duration.ofHours(8));
    e.hospitalAdmission = now.minus(Duration.ofHours(9));
    Icu05Rules.applyK1Window(e);
    Map<String, Object> out = Icu05Rules.evaluate(e);
    assertShape(out);
    List<?> windows = (List<?>) out.get("windows");
    assertEquals(3, windows.size());
    for (Object raw : windows) {
      Map<?, ?> w = (Map<?, ?>) raw;
      assertTrue(w.containsKey("key"));
      assertTrue(w.containsKey("hours"));
      assertTrue(w.containsKey("state"));
      assertTrue(w.containsKey("items"));
    }
    // K1 window stays [max(T0-2h, admission), T0+1h]; no lactate -> not a candidate.
    assertEquals(e.t0.minus(Duration.ofHours(2)), e.k1WindowStart);
    assertEquals(e.t0.plus(Duration.ofHours(1)), e.k1WindowEnd);
    assertNotEquals("septic_shock", out.get("status"));
  }

  @Test
  void readerFailurePathKeepsShape() {
    Icu05SourceReader reader = mock(Icu05SourceReader.class);
    when(reader.collect(anyString(), anyString(), any()))
        .thenThrow(new IllegalStateException("synthetic read failure"));
    @SuppressWarnings("unchecked")
    ObjectProvider<Icu05SourceReader> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(reader);
    Icu05Service service = new Icu05Service(provider, emptyProvider(), emptyProvider());
    Map<String, Object> out = service.evaluate(patient(), now);
    assertShape(out);
    assertEquals("unavailable", out.get("status"));
  }
}
