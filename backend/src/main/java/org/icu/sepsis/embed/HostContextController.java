package org.icu.sepsis.embed;

import java.util.List;
import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
import org.icu.sepsis.api.Envelope;
import org.icu.sepsis.api.Views;
import org.icu.sepsis.integration.HostContextService;
import org.icu.sepsis.integration.SmartCareSourceReader;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

/**
 * Host postMessage bridge endpoint.
 *
 * <p>Matches the SmartCare host protocol used by 科室概览 / 质控看板: after {@code SmartCareReady},
 * the iframe receives {@code SmartCare} with the current patient, then calls this endpoint to bind
 * the patient into the sepsis workspace.
 */
@RestController
@org.springframework.validation.annotation.Validated
public class HostContextController {
  public static class HostContextRequest {
    @NotBlank
    @Size(max = 64)
    @Pattern(regexp = "^[a-fA-F0-9]{24}$")
    public String patientId;

    @Size(max = 200)
    public String account;

    @Size(max = 4096)
    public String token;
  }

  private final HostContextService service;
  private final ObjectProvider<SmartCareSourceReader> reader;
  private final String mode;
  private final EmbedAccess embedAccess;

  public HostContextController(
      HostContextService s,
      ObjectProvider<SmartCareSourceReader> reader,
      EmbedAccess embedAccess,
      @Value("${app.source.mode:demo}") String mode) {
    service = s;
    this.reader = reader;
    this.embedAccess = embedAccess;
    this.mode = mode;
  }

  // Per-caller fixed-window limit so host-context cannot be used to enumerate patients or
  // fill the grant registry. Keyed by remote address + claimed parent origin; bounded map.
  private final java.util.Map<String, long[]> rateWindows =
      new java.util.concurrent.ConcurrentHashMap<>();

  private synchronized void rateLimit(String key) {
    long now = System.currentTimeMillis();
    if (rateWindows.size() > 4096)
      rateWindows.entrySet().removeIf(e -> now - e.getValue()[0] > 60_000);
    long[] w = rateWindows.computeIfAbsent(key, k -> new long[] {now, 0});
    if (now - w[0] > 60_000) {
      w[0] = now;
      w[1] = 0;
    }
    if (++w[1] > 60)
      throw new org.icu.sepsis.api.ApiException(
          org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,
          "HOST_CONTEXT_RATE_LIMITED",
          "宿主上下文请求过于频繁，请稍后再试");
  }

  @PostMapping("/embed-api/host-context")
  public Envelope<?> apply(
      @Valid @RequestBody HostContextRequest r,
      @RequestHeader(value = "Origin", required = false) String origin,
      @RequestParam(value = "parentOrigin", required = false) String parentOrigin,
      javax.servlet.http.HttpServletRequest request) {
    String resolved = parentOrigin != null && !parentOrigin.isBlank() ? parentOrigin : origin;
    if (resolved == null || resolved.isBlank()) resolved = "http://unknown-host";
    rateLimit(request.getRemoteAddr() + "|" + resolved);
    if (!embedAccess.allowsParentOrigin(resolved))
      throw new org.icu.sepsis.api.ApiException(org.springframework.http.HttpStatus.FORBIDDEN,
          "HOST_ORIGIN_DENIED", "宿主来源未配置授权");
    return Envelope.ok(service.apply(resolved, r.patientId, r.account, r.token));
  }

  @GetMapping("/embed-api/source-status")
  public Envelope<?> sourceStatus() {
    SmartCareSourceReader source = reader.getIfAvailable();
    boolean enabled = "smartcare".equalsIgnoreCase(mode);
    return Envelope.ok(
        Views.map(
            "mode",
            mode,
            "enabled",
            enabled,
            "reachable",
            source != null && source.isReadable(),
            "protocol",
            List.of("SmartCareReady", "SmartCare", "select-patient", "SmartCareNavigate")));
  }
}
