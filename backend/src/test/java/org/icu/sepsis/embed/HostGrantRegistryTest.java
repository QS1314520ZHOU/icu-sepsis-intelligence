package org.icu.sepsis.embed;

import static org.junit.jupiter.api.Assertions.*;

import org.icu.sepsis.domain.Domain.Patient;
import org.junit.jupiter.api.Test;

class HostGrantRegistryTest {
  private Patient patient() {
    Patient p = new Patient();
    p.id = "0123456789abcdef01234567";
    p.encounterId = "stay-1";
    p.department = "3439";
    return p;
  }

  @Test void verifiedTicketGrantCarriesRoleSubjectAndDepartmentRead() {
    HostGrantRegistry registry = new HostGrantRegistry();
    var doctor = registry.issue("https://host.example", patient(), "DOCTOR", "dr-1", true, true);
    var grant = registry.lookup(String.valueOf(doctor.get("accessToken")));
    assertTrue(grant.departmentReadAllowed);
    assertTrue(grant.verified);
    assertEquals("host:dr-1", grant.username);
    assertTrue(
        grant.authorities.stream().anyMatch(a -> "ROLE_DOCTOR".equals(a.getAuthority())));
    // revoke really removes host tokens
    registry.revoke(grant);
    assertNull(registry.lookup(String.valueOf(doctor.get("accessToken"))));
  }

  @Test void unverifiedGrantIsPatientScopedNurseOnly() {
    HostGrantRegistry registry = new HostGrantRegistry();
    var nurse = registry.issue("https://host.example", patient(), "NURSE", null, false, false);
    var grant = registry.lookup(String.valueOf(nurse.get("accessToken")));
    assertFalse(grant.departmentReadAllowed);
    assertFalse(grant.verified);
    assertTrue(grant.authorities.stream().anyMatch(a -> "ROLE_NURSE".equals(a.getAuthority())));
  }

  @Test void reissueForSamePatientReplacesPreviousGrant() {
    HostGrantRegistry registry = new HostGrantRegistry();
    var first = registry.issue("https://host.example", patient(), "NURSE", null, false, false);
    registry.issue("https://host.example", patient(), "NURSE", null, false, false);
    assertNull(registry.lookup(String.valueOf(first.get("accessToken"))));
  }
}
