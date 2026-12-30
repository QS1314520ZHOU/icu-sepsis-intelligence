package org.icu.sepsis.integration;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoCredential;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.concurrent.TimeUnit;
import org.bson.UuidRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.util.StringUtils;

/**
 * Independent read-only clients for hospital SmartCare and DataCenter.
 *
 * <p>Do NOT inject these by type alone: {@code businessMongoClient} is {@code @Primary}.
 * Always use {@code @Qualifier("smartcareMongoTemplate")} / {@code @Qualifier("dataCenterMongoTemplate")}.
 *
 * <p>DataCenter never reuses the SmartCare client or credentials. Each side has its own
 * URI / username / password / authSource. Empty username = no-auth.
 */
@Configuration
public class SourceMongoConfig {
  private static final Logger log = LoggerFactory.getLogger(SourceMongoConfig.class);

  /**
   * Fail fast with an actionable message: an unknown mode would otherwise surface as a
   * missing-bean error, and smartcare mode without URIs as a driver parse error.
   */
  @Bean
  public Object sourceModeValidation(
      @Value("${app.source.mode:smartcare}") String mode,
      @Value("${app.source.smartcare.uri:}") String smartcareUri,
      @Value("${app.source.datacenter.uri:}") String dataCenterUri) {
    validateSourceConfig(mode, smartcareUri, dataCenterUri);
    return Boolean.TRUE;
  }

  static void validateSourceConfig(String mode, String smartcareUri, String dataCenterUri) {
    if (!"demo".equals(mode) && !"smartcare".equals(mode))
      throw new IllegalStateException(
          "CLINICAL_SOURCE_MODE must be 'demo' or 'smartcare', got: " + mode);
    if ("smartcare".equals(mode)) {
      if (smartcareUri == null || smartcareUri.isBlank())
        throw new IllegalStateException(
            "CLINICAL_SOURCE_MODE=smartcare but SMARTCARE_MONGO_URI is not configured"
                + " (app.source.smartcare.uri); refusing to start without a SmartCare source");
      if (dataCenterUri == null || dataCenterUri.isBlank())
        throw new IllegalStateException(
            "CLINICAL_SOURCE_MODE=smartcare but DATACENTER_MONGO_URI is not configured"
                + " (app.source.datacenter.uri); refusing to start without a DataCenter source");
    }
  }

  // ---------- SmartCare ----------

  @Bean(destroyMethod = "close", name = "smartcareMongoClient")
  @ConditionalOnProperty(name = "app.source.mode", havingValue = "smartcare")
  public MongoClient smartcareMongoClient(
      @Value("${app.source.smartcare.uri}") String uri,
      @Value("${app.source.smartcare.username:}") String username,
      @Value("${app.source.smartcare.password:}") String password,
      @Value("${app.source.smartcare.auth-source:}") String authSource,
      @Value("${app.source.connect-timeout-ms:5000}") int connectTimeoutMs,
      @Value("${app.source.socket-timeout-ms:15000}") int socketTimeoutMs) {
    return createClient("SmartCare", uri, username, password, authSource, connectTimeoutMs, socketTimeoutMs);
  }

  @Bean(name = "smartcareMongoTemplate")
  @ConditionalOnProperty(name = "app.source.mode", havingValue = "smartcare")
  public MongoTemplate smartcareMongoTemplate(
      @Qualifier("smartcareMongoClient") MongoClient smartcareMongoClient,
      @Value("${app.source.smartcare.uri}") String uri) {
    return templateFor("SmartCare", smartcareMongoClient, uri);
  }

  // ---------- DataCenter (独立 client，禁止复用 SmartCare / @Primary) ----------

  @Bean(destroyMethod = "close", name = "dataCenterMongoClient")
  @ConditionalOnProperty(name = "app.source.mode", havingValue = "smartcare")
  public MongoClient dataCenterMongoClient(
      @Value("${app.source.datacenter.uri}") String uri,
      @Value("${app.source.datacenter.username:}") String username,
      @Value("${app.source.datacenter.password:}") String password,
      @Value("${app.source.datacenter.auth-source:}") String authSource,
      @Value("${app.source.connect-timeout-ms:5000}") int connectTimeoutMs,
      @Value("${app.source.socket-timeout-ms:15000}") int socketTimeoutMs) {
    return createClient("DataCenter", uri, username, password, authSource, connectTimeoutMs, socketTimeoutMs);
  }

  @Bean(name = "dataCenterMongoTemplate")
  @ConditionalOnProperty(name = "app.source.mode", havingValue = "smartcare")
  public MongoTemplate dataCenterMongoTemplate(
      @Qualifier("dataCenterMongoClient") MongoClient dataCenterMongoClient,
      @Value("${app.source.datacenter.uri}") String uri) {
    return templateFor("DataCenter", dataCenterMongoClient, uri);
  }

  /**
   * Fail fast (fail-closed) if either source template is bound to an unexpected database, or a
   * source account is not verifiably read-only.
   */
  @Bean
  @ConditionalOnProperty(name = "app.source.mode", havingValue = "smartcare")
  public Object dataCenterMongoSanityCheck(
      @Qualifier("dataCenterMongoTemplate") MongoTemplate dataCenterMongoTemplate,
      @Qualifier("smartcareMongoTemplate") MongoTemplate smartcareMongoTemplate,
      @Qualifier("dataCenterMongoClient") MongoClient dataCenterMongoClient,
      @Qualifier("smartcareMongoClient") MongoClient smartcareMongoClient,
      @Value("${app.source.smartcare.username:}") String smartcareUser,
      @Value("${app.source.datacenter.username:}") String dataCenterUser,
      @Value("${app.source.smartcare.uri:}") String smartcareUri,
      @Value("${app.source.datacenter.uri:}") String dataCenterUri,
      @Value("${app.source.require-read-only-account:true}") boolean requireReadOnly,
      @Value("${app.source.allow-no-auth:false}") boolean allowNoAuth) {
    String dcDb = dataCenterMongoTemplate.getDb().getName();
    String scDb = smartcareMongoTemplate.getDb().getName();
    if (!"SmartCare".equalsIgnoreCase(scDb) && !scDb.toLowerCase().startsWith("smartcare"))
      throw new IllegalStateException(
          "smartcareMongoTemplate is bound to unexpected database: " + scDb);
    if (!"DataCenter".equalsIgnoreCase(dcDb) && !dcDb.toLowerCase().startsWith("datacenter"))
      throw new IllegalStateException(
          "dataCenterMongoTemplate is bound to unexpected database: " + dcDb);
    if (scDb.equalsIgnoreCase(dcDb))
      throw new IllegalStateException("SmartCare and DataCenter must be different databases");
    if (dataCenterMongoClient == smartcareMongoClient)
      throw new IllegalStateException("DataCenter MongoClient must not be the SmartCare client");
    smartcareMongoTemplate.getDb().runCommand(new org.bson.Document("ping", 1));
    dataCenterMongoTemplate.getDb().runCommand(new org.bson.Document("ping", 1));
    if (requireReadOnly) {
      verifyReadOnly(
          "SmartCare", smartcareMongoTemplate, effectiveUser(smartcareUser, smartcareUri), allowNoAuth);
      verifyReadOnly(
          "DataCenter", dataCenterMongoTemplate, effectiveUser(dataCenterUser, dataCenterUri), allowNoAuth);
    } else {
      // Explicit opt-out (SOURCE_REQUIRE_READ_ONLY_ACCOUNT=false): a writable source
      // account may start, but never silently. The read-only template wrapper still
      // blocks writes through this application; the account itself remains writable.
      log.warn(
          "SOURCE_REQUIRE_READ_ONLY_ACCOUNT=false: source read-only account check SKIPPED;"
              + " SmartCare/DataCenter accounts may hold write privileges."
              + " Application writes to source databases remain blocked by the read-only template.");
    }
    log.info("Mongo sources OK: SmartCare db={}, DataCenter db={}", scDb, dcDb);
    return Boolean.TRUE;
  }

  static String effectiveUser(String configured, String uri) {
    if (configured != null && !configured.isBlank()) return configured;
    try {
      return uri == null || uri.isBlank() ? "" : new ConnectionString(uri).getUsername();
    } catch (RuntimeException e) {
      return "";
    }
  }

  static final java.util.Set<String> WRITE_ACTIONS =
      java.util.Set.of(
          "insert", "update", "remove", "createCollection", "createIndex", "dropCollection",
          "dropDatabase", "renameCollection", "convertToCapped", "collMod", "createUser",
          "dropUser", "grantRole", "revokeRole", "*", "anyAction");

  /**
   * The authenticated source account must hold no write privilege on any database. No-auth
   * sources cannot be verified and are refused unless explicitly allowed for an isolated LAN.
   */
  static void verifyReadOnly(
      String label, MongoTemplate template, String username, boolean allowNoAuth) {
    if (username == null || username.isBlank()) {
      if (allowNoAuth) {
        log.warn(
            "{} source is no-auth and SOURCE_ALLOW_NO_AUTH=true; read-only account NOT verified",
            label);
        return;
      }
      throw new IllegalStateException(
          label
              + " source has no username; a verifiable read-only account is required"
              + " (or set SOURCE_ALLOW_NO_AUTH=true only on an isolated LAN after risk review)");
    }
    org.bson.Document status;
    try {
      status =
          template
              .getDb()
              .runCommand(
                  new org.bson.Document("connectionStatus", 1).append("showPrivileges", true));
    } catch (RuntimeException e) {
      throw new IllegalStateException(
          label + " source read-only verification failed (connectionStatus): " + e.getClass().getSimpleName(),
          e);
    }
    assertReadOnlyPrivileges(label, status);
  }

  @SuppressWarnings("unchecked")
  public static void assertReadOnlyPrivileges(String label, org.bson.Document connectionStatus) {
    Object authInfo = connectionStatus.get("authInfo");
    Object privileges =
        authInfo instanceof org.bson.Document
            ? ((org.bson.Document) authInfo).get("authenticatedUserPrivileges")
            : null;
    if (!(privileges instanceof java.util.List) || ((java.util.List<?>) privileges).isEmpty())
      throw new IllegalStateException(
          label
              + " source account privileges could not be verified; refusing to start"
              + " (or explicitly set SOURCE_REQUIRE_READ_ONLY_ACCOUNT=false to skip this check)");
    for (Object raw : (java.util.List<?>) privileges) {
      if (!(raw instanceof org.bson.Document)) continue;
      Object actions = ((org.bson.Document) raw).get("actions");
      if (actions instanceof java.util.List)
        for (Object action : (java.util.List<?>) actions)
          if (WRITE_ACTIONS.contains(String.valueOf(action)))
            throw new IllegalStateException(
                label
                    + " source account holds write privilege '"
                    + action
                    + "'; use a read-only (read role) account, or explicitly set"
                    + " SOURCE_REQUIRE_READ_ONLY_ACCOUNT=false to allow a writable account"
                    + " (startup then logs a warning; application source writes stay blocked)");
    }
  }

  private static MongoClient createClient(
      String label,
      String uri,
      String username,
      String password,
      String authSource,
      int connectTimeoutMs,
      int socketTimeoutMs) {
    if (uri == null || uri.isBlank())
      throw new IllegalStateException(
          label + " Mongo URI is not configured; set the corresponding *_MONGO_URI env var");
    ConnectionString cs = new ConnectionString(uri);
    String db = cs.getDatabase();
    // Never echo the URI: it may embed credentials.
    if (db == null || db.isBlank())
      throw new IllegalStateException(label + " Mongo URI must include a database name");

    MongoClientSettings.Builder builder =
        MongoClientSettings.builder()
            .applyConnectionString(cs)
            .applyToClusterSettings(
                s -> s.serverSelectionTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS))
            .applyToSocketSettings(s -> s.connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS))
            .applicationName("icu-sepsis-" + label.toLowerCase())
            .uuidRepresentation(UuidRepresentation.JAVA_LEGACY);

    // Credentials only for THIS client. Never inherit from the other source or @Primary.
    if (StringUtils.hasText(username)) {
      String authDb = StringUtils.hasText(authSource) ? authSource : db;
      builder.credential(
          MongoCredential.createCredential(username.trim(), authDb, (password == null ? "" : password).toCharArray()));
      log.info("{} client auth: user={} authSource={}", label, org.icu.sepsis.api.LogMask.user(username), authDb);
    } else {
      log.info("{} client: no-auth (empty username)", label);
    }

    if (cs.getSocketTimeout() == null) {
      builder.applyToSocketSettings(s -> s.readTimeout(socketTimeoutMs, TimeUnit.MILLISECONDS));
    }
    return MongoClients.create(builder.build());
  }

  private static MongoTemplate templateFor(String label, MongoClient client, String uri) {
    String path = new ConnectionString(uri).getDatabase();
    if (path == null || path.isBlank())
      throw new IllegalStateException(label + " Mongo URI must include a database name");
    // Write-blocking wrapper: even a misconfigured writable account cannot be written through
    // this template (template methods + getCollection/getDb proxies all deny writes).
    return new ReadOnlyMongoTemplate(client, path, label);
  }
}
