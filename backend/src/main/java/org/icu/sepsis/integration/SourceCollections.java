package org.icu.sepsis.integration;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Configurable source collection names for the SmartCare / DataCenter read layer.
 *
 * <p>Defaults are the collection names confirmed by the 2026-12-25 read-only source audit
 * (SmartCare {@code patient/bedside/score/bGATemp/configParam/nurseRecords/tubeExe},
 * DataCenter lab detail {@code VI_ICU_EXAM_ITEM}). The dated lab detail collection
 * ({@code VI_ICU_EXAM_ITEM_20261116}) is a snapshot whose name will rot; it stays in the
 * default list only because the live collection is an 8-day slice, and deployments must
 * override {@code SOURCE_LAB_DETAIL_COLLECTIONS} when the snapshot is replaced. A blank
 * override is a startup error, never a silent fallback to a guessed collection.
 */
@Component
public class SourceCollections {
  public final String patient;
  public final String bedside;
  public final String score;
  public final String bloodGas;
  public final String parameterDictionary;
  public final String nurseRecords;
  public final String tube;
  public final List<String> labDetailCollections;

  public SourceCollections(
      @Value("${app.source.collections.patient:patient}") String patient,
      @Value("${app.source.collections.bedside:bedside}") String bedside,
      @Value("${app.source.collections.score:score}") String score,
      @Value("${app.source.collections.blood-gas:bGATemp}") String bloodGas,
      @Value("${app.source.collections.parameter-dictionary:configParam}")
          String parameterDictionary,
      @Value("${app.source.collections.nurse-records:nurseRecords}") String nurseRecords,
      @Value("${app.source.collections.tube:tubeExe}") String tube,
      @Value(
              "${app.source.collections.lab-detail:VI_ICU_EXAM_ITEM,VI_ICU_EXAM_ITEM_20261116}")
          String labDetail) {
    this.patient = require("app.source.collections.patient", patient);
    this.bedside = require("app.source.collections.bedside", bedside);
    this.score = require("app.source.collections.score", score);
    this.bloodGas = require("app.source.collections.blood-gas", bloodGas);
    this.parameterDictionary =
        require("app.source.collections.parameter-dictionary", parameterDictionary);
    this.nurseRecords = require("app.source.collections.nurse-records", nurseRecords);
    this.tube = require("app.source.collections.tube", tube);
    this.labDetailCollections = parseLabDetailCollections(labDetail);
  }

  /** Audit-confirmed defaults, used by tests and the legacy two-argument reader constructor. */
  public static SourceCollections defaults() {
    return new SourceCollections(
        "patient",
        "bedside",
        "score",
        "bGATemp",
        "configParam",
        "nurseRecords",
        "tubeExe",
        "VI_ICU_EXAM_ITEM,VI_ICU_EXAM_ITEM_20261116");
  }

  static List<String> parseLabDetailCollections(String raw) {
    List<String> out = new ArrayList<>();
    if (raw != null) {
      for (String part : raw.split(",")) {
        String name = part.trim();
        if (!name.isEmpty() && !out.contains(name)) out.add(name);
      }
    }
    if (out.isEmpty())
      throw new IllegalStateException(
          "app.source.collections.lab-detail (SOURCE_LAB_DETAIL_COLLECTIONS) must name at least"
              + " one DataCenter lab detail collection; refusing to guess");
    return List.copyOf(out);
  }

  private static String require(String property, String value) {
    if (value == null || value.isBlank())
      throw new IllegalStateException(
          property + " must not be blank; refusing to guess a source collection name");
    return value.trim();
  }
}
