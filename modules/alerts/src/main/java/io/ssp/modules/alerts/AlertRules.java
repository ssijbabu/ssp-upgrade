package io.ssp.modules.alerts;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.OwnerReferenceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.quarkus.scheduler.Scheduled;
import io.ssp.api.v1alpha1.ReleaseBinding;
import jakarta.enterprise.context.ApplicationScoped;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Alert rules (plan week 23). Each binding's rules (from the alert-rules trait) are kept in a
 * ConfigMap {@code alert-rules-<binding>} in its application namespace on the hub, owned by the
 * binding (so they go away with it). Every 30 seconds they are combined into the ConfigMap {@code
 * ssp-alert-rules} that the stack's Prometheus loads, and Prometheus is reloaded while the files
 * change. A real stack delivers the same ConfigMap to its observability cluster.
 */
@ApplicationScoped
public class AlertRules {

  private static final Logger LOG = Logger.getLogger(AlertRules.class);
  public static final String LABEL = "ssp.io/alert-rules";
  static final String TARGET = "ssp-alert-rules";

  private final KubernetesClient client;
  private final String namespace;
  private final String prometheus;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
  private volatile String lastHash = "";
  private volatile Instant changedAt = Instant.EPOCH;

  public AlertRules(
      KubernetesClient client,
      @ConfigProperty(name = "ssp.observer.namespace", defaultValue = "ssp-observe")
          String namespace,
      @ConfigProperty(
              name = "ssp.observer.prometheus-url",
              defaultValue = "http://prometheus.ssp-observe.svc:9090")
          String prometheus) {
    this.client = client;
    this.namespace = namespace;
    this.prometheus = prometheus;
  }

  /** Keeps a binding's rules (none: removes them). */
  public static void apply(KubernetesClient client, ReleaseBinding b, List<ObjectNode> rules) {
    String name = "alert-rules-" + b.getMetadata().getName();
    var ref = client.configMaps().inNamespace(b.getMetadata().getNamespace()).withName(name);
    if (rules.isEmpty()) {
      if (ref.get() != null) {
        ref.delete();
      }
      return;
    }
    List<Object> groups = new ArrayList<>();
    for (ObjectNode r : rules) {
      r.path("spec")
          .path("groups")
          .forEach(g -> groups.add(Serialization.jsonMapper().convertValue(g, Map.class)));
    }
    ConfigMap cm =
        new ConfigMapBuilder()
            .withNewMetadata()
            .withName(name)
            .withNamespace(b.getMetadata().getNamespace())
            .withLabels(Map.of(LABEL, "true", "ssp.io/managed", "true"))
            .withOwnerReferences(
                new OwnerReferenceBuilder()
                    .withApiVersion(b.getApiVersion())
                    .withKind(b.getKind())
                    .withName(b.getMetadata().getName())
                    .withUid(b.getMetadata().getUid())
                    .build())
            .endMetadata()
            .withData(
                Map.of(
                    "rules.yaml",
                    Serialization.asYaml(Map.of("groups", groups)).replaceFirst("^---\n", "")))
            .build();
    client.resource(cm).forceConflicts().serverSideApply();
  }

  private volatile String lastError;

  /** Combines every binding's rules for Prometheus. */
  @Scheduled(every = "30s", delayed = "30s")
  void sync() {
    try {
      Map<String, String> data = new TreeMap<>();
      for (ConfigMap cm :
          client.configMaps().inAnyNamespace().withLabel(LABEL, "true").list().getItems()) {
        if (cm.getMetadata().getNamespace().startsWith("app-") && cm.getData() != null) {
          data.put(
              cm.getMetadata().getNamespace() + "_" + cm.getMetadata().getName() + ".yaml",
              cm.getData().get("rules.yaml"));
        } else if (cm.getMetadata().getNamespace().startsWith("ssp-module-")
            && cm.getData() != null) {
          // Rules a module ships (observability.alertRules in its module.yaml).
          cm.getData()
              .forEach(
                  (file, rules) -> data.put(cm.getMetadata().getNamespace() + "_" + file, rules));
        }
      }
      String hash = Integer.toHexString(data.hashCode());
      if (!hash.equals(lastHash)) {
        // No Namespace lookup first: the module may not read namespaces, and applying fails
        // plainly when the stack's observability namespace is missing.
        client
            .resource(
                new ConfigMapBuilder()
                    .withNewMetadata()
                    .withName(TARGET)
                    .withNamespace(namespace)
                    .endMetadata()
                    .withData(data)
                    .build())
            .forceConflicts()
            .serverSideApply();
        lastHash = hash;
        changedAt = Instant.now();
        LOG.infof("alert rules: %d binding(s)", data.size());
      }
      // The kubelet updates mounted ConfigMaps within about a minute: reload until then.
      if (Duration.between(changedAt, Instant.now()).compareTo(Duration.ofMinutes(3)) < 0) {
        http.send(
            HttpRequest.newBuilder(URI.create(prometheus + "/-/reload"))
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.discarding());
      }
      lastError = null;
    } catch (Exception e) {
      // Visible, once per distinct problem: a silent failure here means no alert ever fires.
      if (!String.valueOf(e.getMessage()).equals(lastError)) {
        LOG.warnf("alert rules not synced to %s/%s: %s", namespace, TARGET, e.getMessage());
        lastError = String.valueOf(e.getMessage());
      }
    }
  }
}
