package io.ssp.controllers.observability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.api.model.authentication.TokenReview;
import io.fabric8.kubernetes.api.model.authentication.TokenReviewBuilder;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReview;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReviewBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * The observer API (plan week 22): a component's logs and metrics across every cluster it runs on,
 * from the stack's observability backends (Loki, Prometheus), for people allowed to see the
 * application. The caller sends its own bearer token in {@code X-SSP-Token} (the API server's
 * service proxy does not pass {@code Authorization} on); SSP checks it (TokenReview) and asks the
 * hub whether that user may read the application's release bindings (SubjectAccessReview). Hub RBAC
 * therefore decides who sees which logs.
 */
@Path("/observer/v1/applications/{application}/components/{component}")
@Produces(MediaType.APPLICATION_JSON)
public class ObserverResource {

  static final Pattern NAME = Pattern.compile("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$");
  private static final ObjectMapper JSON = new ObjectMapper();

  private final KubernetesClient client;
  private final String loki;
  private final String prometheus;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  public ObserverResource(
      KubernetesClient client,
      @ConfigProperty(
              name = "ssp.observer.loki-url",
              defaultValue = "http://loki.ssp-observe.svc:3100")
          String loki,
      @ConfigProperty(
              name = "ssp.observer.prometheus-url",
              defaultValue = "http://prometheus.ssp-observe.svc:9090")
          String prometheus) {
    this.client = client;
    this.loki = loki;
    this.prometheus = prometheus;
  }

  /** One log line, with where it came from. */
  public record LogLine(String time, String cluster, String environment, String pod, String line) {}

  /** CPU (cores) and memory (bytes) of the component per cluster. */
  public record Usage(String cluster, Double cpu, Double memoryBytes) {}

  @GET
  @Path("/logs")
  public List<LogLine> logs(
      @HeaderParam("X-SSP-Token") String token,
      @PathParam("application") String application,
      @PathParam("component") String component,
      @QueryParam("environment") String environment,
      @QueryParam("since") @jakarta.ws.rs.DefaultValue("1h") String since,
      @QueryParam("limit") @jakarta.ws.rs.DefaultValue("200") int limit) {
    authorize(token, application);
    String selector = selector(application, component, environment, "=");
    long end = Instant.now().toEpochMilli() * 1_000_000L;
    long start = end - duration(since).toNanos();
    JsonNode result =
        get(
            loki
                + "/loki/api/v1/query_range?query="
                + enc(selector)
                + "&start="
                + start
                + "&end="
                + end
                + "&limit="
                + Math.min(Math.max(limit, 1), 5000)
                + "&direction=backward");
    List<LogLine> out = new ArrayList<>();
    for (JsonNode stream : result.path("data").path("result")) {
      JsonNode l = stream.path("stream");
      for (JsonNode v : stream.path("values")) {
        out.add(
            new LogLine(
                Instant.ofEpochMilli(v.get(0).asLong() / 1_000_000L).toString(),
                l.path("ssp_cluster").asText(),
                l.path("ssp_environment").asText(),
                l.path("k8s_pod_name").asText(),
                v.get(1).asText()));
      }
    }
    out.sort((a, b) -> b.time().compareTo(a.time()));
    return out.size() > limit ? out.subList(0, limit) : out;
  }

  @GET
  @Path("/metrics")
  public List<Usage> metrics(
      @HeaderParam("X-SSP-Token") String token,
      @PathParam("application") String application,
      @PathParam("component") String component,
      @QueryParam("environment") String environment) {
    authorize(token, application);
    String sel =
        selector(application, component, environment, "=").replace("{", "").replace("}", "");
    Map<String, Double> cpu =
        byCluster("sum by (ssp_cluster) ({__name__=~\"k8s_pod_cpu_usage.*\"," + sel + "})");
    Map<String, Double> mem =
        byCluster(
            "sum by (ssp_cluster) ({__name__=~\"k8s_pod_memory_working_set.*\"," + sel + "})");
    List<Usage> out = new ArrayList<>();
    java.util.TreeSet<String> clusters = new java.util.TreeSet<>(cpu.keySet());
    clusters.addAll(mem.keySet());
    for (String c : clusters) {
      out.add(new Usage(c, cpu.get(c), mem.get(c)));
    }
    return out;
  }

  /**
   * One alert rule of the component in one environment, as the stack's Prometheus evaluates it:
   * inactive, pending (the condition holds, not yet for long enough) or firing.
   */
  public record AlertRule(
      String name,
      String environment,
      String expr,
      Double forSeconds,
      String severity,
      String summary,
      String state,
      String health,
      String lastError,
      String activeAt,
      String value) {}

  /** The component's alert rules (from its alert-rules trait) and their state now. */
  @GET
  @Path("/alerts")
  public List<AlertRule> alerts(
      @HeaderParam("X-SSP-Token") String token,
      @PathParam("application") String application,
      @PathParam("component") String component,
      @QueryParam("environment") String environment) {
    authorize(token, application);
    check(component);
    if (environment != null && !environment.isBlank()) {
      check(environment);
    }
    return alertRules(
        get(prometheus + "/api/v1/rules?type=alert"), application, component, environment);
  }

  /** The rules of Prometheus' /api/v1/rules answer that belong to the component. */
  static List<AlertRule> alertRules(
      JsonNode rules, String application, String component, String environment) {
    List<AlertRule> out = new ArrayList<>();
    for (JsonNode group : rules.path("data").path("groups")) {
      for (JsonNode r : group.path("rules")) {
        JsonNode l = r.path("labels");
        if (!application.equals(l.path("ssp_application").asText())
            || !component.equals(l.path("ssp_component").asText())) {
          continue;
        }
        String env = l.path("ssp_environment").asText();
        if (environment != null && !environment.isBlank() && !environment.equals(env)) {
          continue;
        }
        // The most advanced instance decides: firing over pending.
        String activeAt = null;
        String value = null;
        for (JsonNode a : r.path("alerts")) {
          if (activeAt == null || "firing".equals(a.path("state").asText())) {
            activeAt = a.path("activeAt").asText(null);
            value = a.path("value").asText(null);
          }
        }
        out.add(
            new AlertRule(
                r.path("name").asText(),
                env,
                r.path("query").asText(),
                r.has("duration") ? r.path("duration").asDouble() : null,
                l.path("severity").asText(null),
                r.path("annotations").path("summary").asText(null),
                r.path("state").asText("inactive"),
                r.path("health").asText(null),
                r.path("lastError").asText(null),
                activeAt,
                value));
      }
    }
    out.sort(java.util.Comparator.comparing(AlertRule::environment).thenComparing(AlertRule::name));
    return out;
  }

  /** Loki and Prometheus label selector (OTLP attributes with dots become underscores). */
  static String selector(String application, String component, String environment, String op) {
    check(application);
    check(component);
    StringBuilder sb =
        new StringBuilder(
            "{ssp_application"
                + op
                + "\""
                + application
                + "\",ssp_component"
                + op
                + "\""
                + component
                + "\"");
    if (environment != null && !environment.isBlank()) {
      check(environment);
      sb.append(",ssp_environment").append(op).append("\"").append(environment).append("\"");
    }
    return sb.append("}").toString();
  }

  private Map<String, Double> byCluster(String query) {
    JsonNode result = get(prometheus + "/api/v1/query?query=" + enc(query));
    Map<String, Double> out = new LinkedHashMap<>();
    for (JsonNode r : result.path("data").path("result")) {
      out.put(r.path("metric").path("ssp_cluster").asText(), r.path("value").get(1).asDouble());
    }
    return out;
  }

  /** The caller must be allowed to read the application's release bindings on the hub. */
  void authorize(String token, String application) {
    check(application);
    if (token == null || token.isBlank()) {
      throw new WebApplicationException(
          "send your bearer token in X-SSP-Token", Response.Status.UNAUTHORIZED);
    }
    TokenReview review =
        client
            .resource(new TokenReviewBuilder().withNewSpec().withToken(token).endSpec().build())
            .create();
    if (review.getStatus() == null || !Boolean.TRUE.equals(review.getStatus().getAuthenticated())) {
      throw new WebApplicationException("the token is not valid", Response.Status.UNAUTHORIZED);
    }
    var user = review.getStatus().getUser();
    SubjectAccessReview sar =
        client
            .resource(
                new SubjectAccessReviewBuilder()
                    .withNewSpec()
                    .withUser(user.getUsername())
                    .withGroups(user.getGroups())
                    .withUid(user.getUid())
                    .withNewResourceAttributes()
                    .withNamespace("app-" + application)
                    .withGroup("ssp.io")
                    .withResource("releasebindings")
                    .withVerb("get")
                    .endResourceAttributes()
                    .endSpec()
                    .build())
            .create();
    if (sar.getStatus() == null || !Boolean.TRUE.equals(sar.getStatus().getAllowed())) {
      throw new WebApplicationException(
          user.getUsername() + " may not read application " + application,
          Response.Status.FORBIDDEN);
    }
  }

  private JsonNode get(String url) {
    try {
      HttpResponse<String> r =
          http.send(
              HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      if (r.statusCode() / 100 != 2) {
        throw new WebApplicationException(
            "observability backend: " + r.statusCode(), Response.Status.BAD_GATEWAY);
      }
      return JSON.readTree(r.body());
    } catch (IOException e) {
      throw new WebApplicationException(
          "observability backend unreachable: " + e.getMessage(), Response.Status.BAD_GATEWAY);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new WebApplicationException(Response.Status.SERVICE_UNAVAILABLE);
    }
  }

  static Duration duration(String s) {
    var m = Pattern.compile("^(\\d+)([smhd])$").matcher(s == null ? "" : s);
    if (!m.matches()) {
      throw new WebApplicationException(
          "since must look like 30m, 2h or 1d", Response.Status.BAD_REQUEST);
    }
    long n = Long.parseLong(m.group(1));
    return switch (m.group(2)) {
      case "s" -> Duration.ofSeconds(n);
      case "m" -> Duration.ofMinutes(n);
      case "h" -> Duration.ofHours(n);
      default -> Duration.ofDays(n);
    };
  }

  private static void check(String name) {
    if (name == null || !NAME.matcher(name).matches()) {
      throw new WebApplicationException("invalid name " + name, Response.Status.BAD_REQUEST);
    }
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }
}
