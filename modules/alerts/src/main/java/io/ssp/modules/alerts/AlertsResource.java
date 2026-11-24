package io.ssp.modules.alerts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.api.model.Event;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.sdk.Access;
import io.ssp.sdk.ModuleApiFilter;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** The alerts module API (ADR-013 contract 9): alert rules with their state, and incidents. */
@Path("/alerts/v1")
@Produces(MediaType.APPLICATION_JSON)
public class AlertsResource {
  static final Pattern NAME = Pattern.compile("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$");
  private static final ObjectMapper JSON = new ObjectMapper();

  private final KubernetesClient client;
  private final String prometheus;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  @Context ContainerRequestContext request;

  public AlertsResource(
      KubernetesClient client,
      @ConfigProperty(
              name = "ssp.observer.prometheus-url",
              defaultValue = "http://prometheus.ssp-observe.svc:9090")
          String prometheus) {
    this.client = client;
    this.prometheus = prometheus;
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
  @Path("/applications/{application}/components/{component}/alerts")
  public List<AlertRule> alerts(
      @PathParam("application") String application,
      @PathParam("component") String component,
      @QueryParam("environment") String environment) {
    authorize(application);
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

  /** One incident: a Warning event "Incident" on a release binding. */
  public record Incident(
      String application,
      String binding,
      String component,
      String environment,
      String message,
      String severity,
      String module,
      int count,
      String firstSeen,
      String lastSeen) {}

  @GET
  @Path("/incidents")
  public List<Incident> incidents(@QueryParam("application") String application) {
    if (application != null && !application.isBlank()) {
      authorize(application);
    }
    var events =
        application == null || application.isBlank()
            ? client
                .v1()
                .events()
                .inAnyNamespace()
                .withField("reason", "Incident")
                .list()
                .getItems()
            : client
                .v1()
                .events()
                .inNamespace("app-" + application)
                .withField("reason", "Incident")
                .list()
                .getItems();
    List<Incident> out = new ArrayList<>();
    io.ssp.sdk.Caller caller = ModuleApiFilter.caller(request);
    for (Event e : events) {
      String ns = e.getMetadata().getNamespace();
      if (!ns.startsWith("app-") || !"ReleaseBinding".equals(e.getInvolvedObject().getKind())) {
        continue;
      }
      if ((application == null || application.isBlank())
          && !Access.allowed(client, caller, "get", "ssp.io", "releasebindings", ns)) {
        continue;
      }
      Map<String, String> ann =
          e.getMetadata().getAnnotations() == null ? Map.of() : e.getMetadata().getAnnotations();
      String binding = e.getInvolvedObject().getName();
      out.add(
          new Incident(
              ns.substring(4),
              binding,
              ann.getOrDefault("ssp.io/component", binding.replaceAll("-[a-z0-9]+$", "")),
              ann.getOrDefault(
                  "ssp.io/environment", binding.substring(binding.lastIndexOf('-') + 1)),
              e.getMessage(),
              ann.getOrDefault("ssp.io/severity", "warning"),
              ann.getOrDefault("ssp.io/module", "alerts"),
              e.getCount() == null ? 1 : e.getCount(),
              e.getFirstTimestamp(),
              e.getLastTimestamp()));
    }
    out.sort(
        java.util.Comparator.comparing((Incident i) -> i.lastSeen() == null ? "" : i.lastSeen())
            .reversed());
    return out;
  }

  void authorize(String application) {
    check(application);
    Access.require(
        client,
        ModuleApiFilter.caller(request),
        "get",
        "ssp.io",
        "releasebindings",
        "app-" + application);
  }

  private static void check(String name) {
    if (name == null || !NAME.matcher(name).matches()) {
      throw new WebApplicationException("invalid name " + name, Response.Status.BAD_REQUEST);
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
            "prometheus: " + r.statusCode(), Response.Status.BAD_GATEWAY);
      }
      return JSON.readTree(r.body());
    } catch (java.io.IOException e) {
      throw new WebApplicationException(
          "prometheus unreachable: " + e.getMessage(), Response.Status.BAD_GATEWAY);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new WebApplicationException(Response.Status.SERVICE_UNAVAILABLE);
    }
  }
}
