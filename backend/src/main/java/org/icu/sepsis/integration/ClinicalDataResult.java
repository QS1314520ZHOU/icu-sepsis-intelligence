package org.icu.sepsis.integration;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.icu.sepsis.domain.Domain.Observation;

/**
 * Observations plus read-layer provenance for {@code clinical-data}.
 *
 * <p>{@code sources} makes a failed or missing source collection explicit instead of
 * indistinguishable from "no data": each entry is {@code {source, collection, status,
 * records}} with status {@code ok} / {@code partial} / {@code unavailable} /
 * {@code collection_missing} / {@code not_applicable} / {@code demo_store}.
 * Excluded-time counts are {@code null} when they could not be
 * counted (never reported as 0), so future/invalid source times are visible rather than
 * silently dropped by the time-window query.
 */
public final class ClinicalDataResult {
  public final List<Observation> items;
  public final List<Map<String, Object>> sources;
  public final Long excludedFutureTimeCount;
  public final Long excludedInvalidTimeCount;
  public final Instant latestEventTime;

  public ClinicalDataResult(
      List<Observation> items,
      List<Map<String, Object>> sources,
      Long excludedFutureTimeCount,
      Long excludedInvalidTimeCount) {
    this.items = items;
    this.sources = sources;
    this.excludedFutureTimeCount = excludedFutureTimeCount;
    this.excludedInvalidTimeCount = excludedInvalidTimeCount;
    Instant latest = null;
    for (Observation o : items)
      if (o.eventTime != null && (latest == null || o.eventTime.isAfter(latest)))
        latest = o.eventTime;
    this.latestEventTime = latest;
  }

  /** Demo store result: clearly labelled simulated, no source counts claimed. */
  public static ClinicalDataResult demo(List<Observation> items) {
    List<Map<String, Object>> sources = new ArrayList<>();
    sources.add(source("demo", "sepsis_clinical_observation", "demo_store", items.size()));
    return new ClinicalDataResult(items, sources, null, null);
  }

  public static Map<String, Object> source(
      String source, String collection, String status, int records) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("source", source);
    m.put("collection", collection);
    m.put("status", status);
    m.put("records", records);
    return m;
  }
}
