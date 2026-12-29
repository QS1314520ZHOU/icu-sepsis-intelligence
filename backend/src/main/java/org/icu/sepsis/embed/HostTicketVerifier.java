package org.icu.sepsis.embed;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.icu.sepsis.api.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Verifiable host ticket for /embed-api/host-context (P0 fail-closed).
 *
 * <p>Ticket format (host server mints it, never the browser): {@code
 * base64url(payloadJson) + "." + base64url(HMAC-SHA256(secret, payloadPart))} where payload is
 * {@code {"patientId":"<24hex>","role":"doctor|nurse|quality","sub":"<host account>",
 * "origin":"<parent origin>","department":"<optional>","exp":<epochSeconds>}}.
 *
 * <p>Rules: secret configured ({@code HOST_TICKET_SECRET}, >=32 chars) → a valid, unexpired,
 * patient- and origin-bound ticket is mandatory for every role and the role/account come only
 * from the ticket (the request {@code account} field is never trusted). No secret and not demo
 * → doctor/quality issuance is refused; only a patient-scoped nurse grant is issued. Demo mode
 * keeps the legacy account hint for local demos only.
 */
@Component
public class HostTicketVerifier {
  public static final class Verified {
    public final String role; // DOCTOR | NURSE | QUALITY
    public final String subject; // host account, may be null
    public final String department; // optional claim, may be null
    public final boolean verified;

    Verified(String role, String subject, String department, boolean verified) {
      this.role = role;
      this.subject = subject;
      this.department = department;
      this.verified = verified;
    }
  }

  private final String secret;
  private final boolean demo;
  private final ObjectMapper json = new ObjectMapper();

  public HostTicketVerifier(
      @Value("${app.embed.host-ticket-secret:}") String secret, @Value("${app.demo}") boolean demo) {
    this.secret = secret == null ? "" : secret.trim();
    this.demo = demo;
    if (!this.secret.isEmpty() && this.secret.length() < 32)
      throw new IllegalStateException("HOST_TICKET_SECRET must be at least 32 characters");
  }

  public boolean ticketRequired() {
    return !secret.isEmpty();
  }

  public boolean demo() {
    return demo;
  }

  /**
   * Resolve the role that may be issued. {@code accountHint} is the untrusted request field;
   * {@code token} is the host ticket.
   */
  public Verified resolve(String token, String accountHint, String patientId, String parentOrigin) {
    if (ticketRequired()) return verify(token, patientId, parentOrigin);
    String hint = accountHint == null ? "" : accountHint.trim().toLowerCase(java.util.Locale.ROOT);
    if (demo) {
      String role =
          "doctor".equals(hint) ? "DOCTOR" : "quality".equals(hint) ? "QUALITY" : "NURSE";
      return new Verified(role, null, null, false);
    }
    if ("doctor".equals(hint) || "quality".equals(hint))
      throw new ApiException(
          HttpStatus.FORBIDDEN,
          "HOST_TICKET_REQUIRED",
          "未配置宿主签名票据（HOST_TICKET_SECRET），拒绝签发医生/质控授权；请宿主服务端签发可验证票据");
    // Unverified fallback: least privilege only (patient-scoped nurse, no department batch).
    return new Verified("NURSE", null, null, false);
  }

  Verified verify(String token, String patientId, String parentOrigin) {
    ApiException invalid =
        new ApiException(HttpStatus.UNAUTHORIZED, "HOST_TICKET_INVALID", "宿主票据无效、过期或与患者/来源不匹配");
    if (token == null || token.isBlank() || token.length() > 4096) throw invalid;
    String[] parts = token.trim().split("\\.", -1);
    if (parts.length != 2) throw invalid;
    byte[] expected = hmac(parts[0]);
    byte[] given;
    try {
      given = Base64.getUrlDecoder().decode(parts[1]);
    } catch (IllegalArgumentException e) {
      throw invalid;
    }
    if (!MessageDigest.isEqual(expected, given)) throw invalid;
    JsonNode p;
    try {
      p = json.readTree(Base64.getUrlDecoder().decode(parts[0]));
    } catch (Exception e) {
      throw invalid;
    }
    long exp = p.path("exp").asLong(0);
    long now = Instant.now().getEpochSecond();
    if (exp <= now || exp > now + 3600) throw invalid; // short-lived, no far-future tickets
    if (!patientId.equals(p.path("patientId").asText(""))) throw invalid;
    String origin = p.path("origin").asText("");
    if (!origin.isEmpty() && !origin.equals(parentOrigin)) throw invalid;
    String roleRaw = p.path("role").asText("").trim().toLowerCase(java.util.Locale.ROOT);
    String role =
        switch (roleRaw) {
          case "doctor" -> "DOCTOR";
          case "nurse" -> "NURSE";
          case "quality" -> "QUALITY";
          default -> throw invalid;
        };
    String sub = p.path("sub").asText("").trim();
    if (sub.length() > 128) sub = sub.substring(0, 128);
    String dept = p.path("department").asText("").trim();
    return new Verified(role, sub.isEmpty() ? null : sub, dept.isEmpty() ? null : dept, true);
  }

  private byte[] hmac(String payloadPart) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return mac.doFinal(payloadPart.getBytes(StandardCharsets.UTF_8));
    } catch (Exception e) {
      throw new IllegalStateException("host ticket verification unavailable", e);
    }
  }
}
