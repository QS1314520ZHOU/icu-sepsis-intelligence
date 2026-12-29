package org.icu.sepsis.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.icu.sepsis.api.Envelope;
import org.icu.sepsis.embed.EmbedAccess;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * CSRF assessment / mitigation.
 *
 * <p>Auth is HTTP Basic (browser-cached, ambient) or a Bearer embed token (not ambient, set by
 * JS). Spring CSRF tokens are disabled because the API is stateless and the iframe client cannot
 * hold a session cookie. Residual risk: a cross-site form/fetch riding cached Basic credentials.
 * Mitigation: state-changing requests must be same-origin (Origin host == Host) or from a
 * configured embed parent origin; {@code Sec-Fetch-Site: cross-site} without a Bearer token is
 * rejected. JSON content types already force a CORS preflight for fetch/XHR, and no CORS is
 * enabled, so cross-origin reads/writes with custom headers fail preflight.
 */
public class CsrfOriginFilter extends OncePerRequestFilter {
  private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS");
  private final EmbedAccess embed;
  private final ObjectMapper json;

  public CsrfOriginFilter(EmbedAccess embed, ObjectMapper json) {
    this.embed = embed;
    this.json = json;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    String path = req.getRequestURI();
    boolean api = path.startsWith("/api/") || path.startsWith("/embed-api/");
    if (api && !SAFE.contains(req.getMethod())) {
      String auth = req.getHeader("Authorization");
      boolean bearer = auth != null && auth.startsWith("Bearer ");
      String fetchSite = req.getHeader("Sec-Fetch-Site");
      String origin = req.getHeader("Origin");
      boolean crossSiteFetch = "cross-site".equals(fetchSite) && !bearer;
      boolean foreignOrigin =
          origin != null
              && !origin.isBlank()
              && !isSameOrigin(origin, req)
              && !embed.allowsParentOrigin(origin);
      // host-context/exchange are called by the iframe itself (same-origin Origin); a foreign
      // Origin there is never legitimate. Bearer calls are not ambient but still origin-checked
      // when an Origin is present and foreign, except revoke from the embed parent flow.
      if (crossSiteFetch || foreignOrigin) {
        res.setStatus(403);
        res.setContentType("application/json;charset=UTF-8");
        json.writeValue(
            res.getOutputStream(), new Envelope<>("CSRF_ORIGIN_DENIED", "跨站请求已被拒绝", null));
        return;
      }
    }
    chain.doFilter(req, res);
  }

  private static boolean isSameOrigin(String origin, HttpServletRequest req) {
    try {
      URI u = URI.create(origin);
      if (u.getHost() == null) return false;
      String host = req.getHeader("Host");
      if (host == null) return false;
      String originAuthority = u.getRawAuthority();
      return originAuthority != null && originAuthority.equalsIgnoreCase(host);
    } catch (RuntimeException e) {
      return false;
    }
  }
}
