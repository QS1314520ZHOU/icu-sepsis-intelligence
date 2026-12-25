package org.icu.sepsis.integration;

import java.time.Instant;
import java.util.List;
import org.icu.sepsis.domain.Domain.Observation;

public interface ClinicalDataProvider {
  List<Observation> observations(String patientId, String encounterId, Instant from, Instant asOf);

  /**
   * Observations with per-source read status and excluded-time counts, for the
   * {@code clinical-data} response. The default claims no source detail; live providers
   * override it so a missing/failed source is explicit rather than empty-looking.
   */
  default ClinicalDataResult result(
      String patientId, String encounterId, Instant from, Instant asOf) {
    List<Observation> items = observations(patientId, encounterId, from, asOf);
    return new ClinicalDataResult(
        items,
        List.of(ClinicalDataResult.source("provider", null, "ok", items.size())),
        null,
        null);
  }
}
