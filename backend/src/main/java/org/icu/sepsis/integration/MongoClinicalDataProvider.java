package org.icu.sepsis.integration;

import java.time.Instant;
import java.util.List;
import org.icu.sepsis.domain.Domain.Observation;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.stereotype.Component;

/**
 * Demo mode only: reads seeded observations from the business store collection
 * {@code sepsis_clinical_observation}. That collection exists in neither SmartCare nor
 * DataCenter (2026-12-25 audit M2); it is not a hospital source and must never be
 * presented as one. Live reads go through {@link SmartCareClinicalDataProvider}.
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name = "app.source.mode",
    havingValue = "demo",
    matchIfMissing = true)
public class MongoClinicalDataProvider implements ClinicalDataProvider {
  private final MongoTemplate db;

  public MongoClinicalDataProvider(MongoTemplate d) {
    db = d;
  }

  public List<Observation> observations(String p, String e, Instant f, Instant a) {
    return db.find(
        Query.query(
                Criteria.where("patientId")
                    .is(p)
                    .and("encounterId")
                    .is(e)
                    .and("eventTime")
                    .gte(f)
                    .lte(a)
                    .and("ingestTime")
                    .lte(a))
            .with(Sort.by(Sort.Direction.DESC, "eventTime"))
            .limit(2000),
        Observation.class);
  }

  @Override
  public ClinicalDataResult result(String p, String e, Instant f, Instant a) {
    return ClinicalDataResult.demo(observations(p, e, f, a));
  }
}
