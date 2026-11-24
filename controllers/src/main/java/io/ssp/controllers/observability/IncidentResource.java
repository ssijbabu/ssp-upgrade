package io.ssp.controllers.observability;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Environment;
import io.ssp.api.v1alpha1.ReleaseBinding;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * Incidents from alerts (plan week 23, S3): the stack's Alertmanager posts firing alerts here.
 * Where the environment turns incidents on ({@code spec.alerting.incidents}), each alert of a
 * component becomes a Warning event "Incident" on its binding, which {@code kubectl describe},
 * Backstage and the incident tooling pick up. Reachable only inside the hub (no route, no
 * credential: Alertmanager calls the Service).
 */
@Path("/incidents/v1/alertmanager")
public class IncidentResource {

  private static final Logger LOG = Logger.getLogger(IncidentResource.class);

  private final KubernetesClient client;

  public IncidentResource(KubernetesClient client) {
    this.client = client;
  }

  /** How many incidents it opened. */
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Map<String, Integer> receive(JsonNode body) {
    int opened = 0;
    for (JsonNode alert : body.path("alerts")) {
      if (!"firing".equals(alert.path("status").asText())) {
        continue;
      }
      JsonNode l = alert.path("labels");
      String app = l.path("ssp_application").asText(null);
      String component = l.path("ssp_component").asText(null);
      String environment = l.path("ssp_environment").asText(null);
      if (app == null || component == null || environment == null || !app.matches("^[a-z0-9-]+$")) {
        continue;
      }
      Environment env = client.resources(Environment.class).withName(environment).get();
      if (env == null || env.getSpec().alerting == null || !env.getSpec().alerting.incidentsOn()) {
        continue;
      }
      ReleaseBinding binding = binding("app-" + app, component, environment);
      if (binding == null) {
        continue;
      }
      String summary =
          alert.path("annotations").path("summary").asText(l.path("alertname").asText());
      Events.warning(
          client,
          binding,
          "Incident",
          l.path("alertname").asText()
              + " ("
              + l.path("severity").asText("warning")
              + "): "
              + summary);
      opened++;
    }
    if (opened > 0) {
      LOG.infof("incidents: %d opened", opened);
    }
    return Map.of("incidents", opened);
  }

  private ReleaseBinding binding(String ns, String component, String environment) {
    for (ReleaseBinding b :
        client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems()) {
      if (!environment.equals(b.getSpec().environment)
          || b.getStatus() == null
          || b.getStatus().release == null) {
        continue;
      }
      if (component.equals(b.getSpec().component)) {
        return b;
      }
      ComponentRelease r =
          client
              .resources(ComponentRelease.class)
              .inNamespace(ns)
              .withName(b.getStatus().release)
              .get();
      if (r != null && component.equals(r.getSpec().component)) {
        return b;
      }
    }
    return null;
  }
}
