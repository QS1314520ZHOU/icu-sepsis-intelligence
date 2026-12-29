package org.icu.sepsis.embed;

import javax.validation.Valid;
import javax.validation.constraints.*;
import org.icu.sepsis.api.*;
import org.icu.sepsis.application.Store;
import org.icu.sepsis.domain.Domain.Patient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@org.springframework.validation.annotation.Validated
public class EmbedController {
  private final EmbedAccess access;
  private final Store store;
  private final HostGrantRegistry hostGrants;
  private final HostTicketVerifier tickets;

  public EmbedController(EmbedAccess a, Store s, HostGrantRegistry h, HostTicketVerifier t) {
    access = a;
    store = s;
    hostGrants = h;
    tickets = t;
  }

  public static class Issue {
    @NotBlank
    @Size(max = 200)
    public String parentOrigin;

    @NotBlank
    @Size(max = 100)
    public String channel;

    @NotBlank
    @Size(max = 128)
    public String patientId;

    @NotBlank
    @Size(max = 128)
    public String encounterId;
  }

  public static class Exchange {
    @NotBlank
    @Size(max = 100)
    public String code;

    @NotBlank
    @Size(max = 200)
    public String parentOrigin;

    @NotBlank
    @Size(max = 100)
    public String channel;
  }

  /** Never enumerate configured parent origins; only answer for the caller's own origin. */
  @GetMapping("/embed-api/config")
  public Envelope<?> config(
      @RequestParam(required = false) @Size(max = 200) String parentOrigin) {
    return Envelope.ok(
        Views.map(
            "parentOriginAllowed",
            parentOrigin != null && access.allowsParentOrigin(parentOrigin),
            "protocolVersion",
            1,
            "demoIssuer",
            access.demo,
            "hostTicketRequired",
            tickets.ticketRequired()));
  }

  @PostMapping("/api/v1/embed-codes")
  public Envelope<?> issue(@Valid @RequestBody Issue r, Authentication a) {
    Patient p = store.patient(r.patientId);
    if (!p.encounterId.equals(r.encounterId))
      throw new ApiException(HttpStatus.CONFLICT, "ENCOUNTER_MISMATCH", "住院上下文不匹配");
    return Envelope.ok(
        Views.map(
            "code",
            access.issue(a, r.parentOrigin, r.channel, p.id, p.encounterId, p.department),
            "expiresInSeconds",
            45));
  }

  @PostMapping("/embed-api/revoke")
  public Envelope<?> revoke() {
    EmbedAccess.Grant grant = EmbedAccess.current();
    access.revoke(grant);
    hostGrants.revoke(grant); // host-context tokens live in the host registry
    return Envelope.ok(Views.map("revoked", grant != null));
  }

  @PostMapping("/embed-api/exchange")
  public Envelope<?> exchange(@Valid @RequestBody Exchange r) {
    return Envelope.ok(access.exchange(r.code, r.parentOrigin, r.channel));
  }
}
