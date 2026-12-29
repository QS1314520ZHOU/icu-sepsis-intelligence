package org.icu.sepsis.embed;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.icu.sepsis.api.ApiException;
import org.icu.sepsis.api.Views;
import org.icu.sepsis.domain.Domain.Patient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/** Host SmartCare patient-context grants for iframe embed (LAN / production host protocol). */
@Component
public class HostGrantRegistry {
  private final Map<String, EmbedAccess.Grant> tokens = new ConcurrentHashMap<>();
  private final java.security.SecureRandom random = new java.security.SecureRandom();

  /**
   * @param role resolved server-side (ticket claim or least-privilege fallback), never the raw
   *     request account field
   * @param departmentReadAllowed only for verified tickets (or demo); unverified grants are
   *     patient-scoped so a forged host-context call cannot enumerate the department
   */
  public synchronized Map<String, Object> issue(
      String parentOrigin,
      Patient patient,
      String role,
      String subject,
      boolean verified,
      boolean departmentReadAllowed) {
    if (parentOrigin == null || parentOrigin.isBlank())
      throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARENT_ORIGIN", "缺少宿主来源");
    if (patient == null || patient.id == null)
      throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PATIENT", "患者上下文无效");
    purge();
    // Anti fill-up: a new grant for the same origin+patient+subject replaces the old one, and
    // each origin is capped well below the global cap so one caller cannot exhaust it.
    String username = subject == null || subject.isBlank() ? "host" : "host:" + subject;
    tokens
        .entrySet()
        .removeIf(
            e ->
                parentOrigin.equals(e.getValue().parentOrigin)
                    && patient.id.equals(e.getValue().patientId)
                    && username.equals(e.getValue().username));
    long perOrigin =
        tokens.values().stream().filter(t -> parentOrigin.equals(t.parentOrigin)).count();
    if (tokens.size() >= 500 || perOrigin >= 150)
      throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "HOST_GRANT_CAPACITY", "宿主授权容量已满");
    EmbedAccess.Grant g = new EmbedAccess.Grant();
    g.username = username;
    String resolved =
        "DOCTOR".equals(role) || "QUALITY".equals(role) || "NURSE".equals(role) ? role : "NURSE";
    g.authorities = new ArrayList<>(List.of(new SimpleGrantedAuthority("ROLE_" + resolved)));
    g.departmentReadAllowed = departmentReadAllowed;
    g.verified = verified;
    g.authSource = verified ? "host-ticket" : "host-unverified";
    g.patientId = patient.id;
    g.encounterId = patient.encounterId;
    g.department = patient.department;
    g.parentOrigin = parentOrigin;
    g.channel = key();
    g.expiresAt = Instant.now().plusSeconds(600);
    String token = key();
    tokens.put(token, g);
    return Views.map(
        "accessToken",
        token,
        "expiresAt",
        g.expiresAt,
        "username",
        g.username,
        "roles",
        g.authorities.stream().map(Object::toString).toArray(),
        "patientId",
        g.patientId,
        "encounterId",
        g.encounterId,
        "department",
        g.department);
  }

  public EmbedAccess.Grant lookup(String token) {
    if (token == null) return null;
    EmbedAccess.Grant g = tokens.get(token);
    if (g != null && !g.expiresAt.isAfter(Instant.now())) {
      tokens.remove(token);
      return null;
    }
    return g;
  }

  public void revoke(EmbedAccess.Grant grant) {
    if (grant != null) tokens.entrySet().removeIf(e -> e.getValue() == grant);
  }

  private void purge() {
    Instant now = Instant.now();
    tokens.entrySet().removeIf(e -> !e.getValue().expiresAt.isAfter(now));
  }

  private String key() {
    byte[] b = new byte[32];
    random.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }
}
