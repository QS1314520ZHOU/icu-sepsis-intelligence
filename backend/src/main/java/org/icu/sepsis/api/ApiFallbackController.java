package org.icu.sepsis.api;

import java.util.LinkedHashSet;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Catch-all for unknown API routes: unified Envelope 404, or 405 (with Allow) when the path is a
 * known endpoint used with the wrong method. Specific mappings win over this pattern; SPA/static
 * routes are untouched.
 */
@RestController
public class ApiFallbackController {
  private final RequestMappingHandlerMapping mappings;

  public ApiFallbackController(RequestMappingHandlerMapping mappings) {
    this.mappings = mappings;
  }

  @RequestMapping({"/api/**", "/embed-api/**"})
  public ResponseEntity<Envelope<Object>> fallback(HttpServletRequest request) {
    String path = request.getRequestURI();
    Set<HttpMethod> allowed = new LinkedHashSet<>();
    mappings
        .getHandlerMethods()
        .keySet()
        .forEach(
            info -> {
              if (info.getPathPatternsCondition() != null) {
                for (PathPattern pattern : info.getPathPatternsCondition().getPatterns()) {
                  if (pattern.matches(org.springframework.http.server.PathContainer.parsePath(path))
                      && !pattern.getPatternString().contains("**")) {
                    info.getMethodsCondition()
                        .getMethods()
                        .forEach(m -> allowed.add(HttpMethod.valueOf(m.name())));
                  }
                }
              }
            });
    if (!allowed.isEmpty() && !allowed.contains(HttpMethod.valueOf(request.getMethod()))) {
      HttpHeaders headers = new HttpHeaders();
      headers.setAllow(allowed);
      return new ResponseEntity<>(
          new Envelope<>("METHOD_NOT_ALLOWED", "请求方法不允许", null),
          headers,
          HttpStatus.METHOD_NOT_ALLOWED);
    }
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new Envelope<>("NOT_FOUND", "记录不存在", null));
  }
}
