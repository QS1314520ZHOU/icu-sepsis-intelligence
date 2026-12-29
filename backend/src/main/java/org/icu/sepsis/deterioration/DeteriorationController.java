package org.icu.sepsis.deterioration;
import java.time.Instant;import org.icu.sepsis.api.Envelope;import org.icu.sepsis.application.Store;import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1") @org.springframework.validation.annotation.Validated public class DeteriorationController{
 private final Store store;private final DeteriorationService service;private final ReviewedLabEvidenceService reviews;
 public DeteriorationController(Store store,DeteriorationService service,ReviewedLabEvidenceService reviews){this.store=store;this.service=service;this.reviews=reviews;}
 /** asOf: optional historical replay instant (read-only); defaults to now, future rejected. */
 @GetMapping("/patients/{id}/deterioration") @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('DOCTOR','NURSE')") public Envelope<?> read(@PathVariable String id,@RequestParam(required=false) @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) Instant asOf){Instant now=Instant.now();if(asOf!=null&&asOf.isAfter(now.plusSeconds(300)))throw new org.icu.sepsis.api.ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,"INVALID_AS_OF","asOf不能晚于当前时间");return Envelope.ok(service.read(store.patient(id),asOf==null?now:asOf));}
 @PostMapping("/patients/{id}/deterioration/lab-reviews")
 @org.springframework.security.access.prepost.PreAuthorize("hasRole('DOCTOR')")
 public Envelope<?> review(@PathVariable String id,@javax.validation.Valid @RequestBody ReviewedLabEvidenceService.Request request,org.springframework.security.core.Authentication actor){return Envelope.ok(reviews.record(store.patient(id),request,actor.getName(),Instant.now()));}
 @org.springframework.beans.factory.annotation.Autowired private SpecialtyEvidenceService specialty;
 @PostMapping("/patients/{id}/deterioration/specialty/{module}")
 @org.springframework.security.access.prepost.PreAuthorize("hasRole('DOCTOR')")
 public Envelope<?> specialty(@PathVariable String id,@PathVariable String module,@javax.validation.Valid @RequestBody SpecialtyEvidenceService.Request request,org.springframework.security.core.Authentication actor){var r=specialty.record(store.patient(id),module,request,actor.getName(),Instant.now());return Envelope.ok(java.util.Map.of("id",r.id,"module",r.module,"withdrawn",r.withdrawn));}

 @org.springframework.beans.factory.annotation.Autowired private DataQualityService quality;
 @org.springframework.beans.factory.annotation.Autowired private RenalMedicationReviewService medicationReview;
 @GetMapping("/patients/{id}/data-quality") @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('DOCTOR','NURSE')") public Envelope<?> quality(@PathVariable String id){return Envelope.ok(quality.read(store.patient(id),Instant.now()));}
 @GetMapping("/patients/{id}/renal-medication-review") @org.springframework.security.access.prepost.PreAuthorize("hasRole('DOCTOR')") public Envelope<?> medications(@PathVariable String id){return Envelope.ok(medicationReview.read(store.patient(id),Instant.now()));}
}
