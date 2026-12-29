package org.icu.sepsis.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Log redaction: usernames / patient ids never appear verbatim in logs. */
public final class LogMask {
  private LogMask() {}

  /** Stable short fingerprint for correlating log lines without leaking the identifier. */
  public static String id(String value) {
    if (value == null || value.isBlank()) return "-";
    try {
      byte[] d =
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      StringBuilder s = new StringBuilder("h:");
      for (int i = 0; i < 4; i++) s.append(String.format("%02x", d[i] & 255));
      return s.toString();
    } catch (Exception e) {
      return "h:?";
    }
  }

  public static String user(String value) {
    return id(value);
  }
}
