package io.ssp.controllers.observability;

import io.fabric8.kubernetes.api.model.EventBuilder;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.ObjectReferenceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.time.Instant;
import org.jboss.logging.Logger;

/**
 * Kubernetes Events for what SSP does to an object (plan week 14), so that {@code kubectl describe}
 * and Backstage show it: a new release delivered, a release waiting for a change window, a build
 * finished. Called on transitions only. Never fails a reconcile.
 */
public final class Events {

  private static final Logger LOG = Logger.getLogger(Events.class);
  static final String COMPONENT = "ssp-controllers";

  private Events() {}

  public static void normal(
      KubernetesClient client, HasMetadata target, String reason, String message) {
    record(client, target, "Normal", reason, message);
  }

  public static void warning(
      KubernetesClient client, HasMetadata target, String reason, String message) {
    record(client, target, "Warning", reason, message);
  }

  static void record(
      KubernetesClient client, HasMetadata target, String type, String reason, String message) {
    try {
      String now = Instant.now().toString();
      client
          .v1()
          .events()
          .inNamespace(
              target.getMetadata().getNamespace() == null
                  ? "default"
                  : target.getMetadata().getNamespace())
          .resource(
              new EventBuilder()
                  .withNewMetadata()
                  .withGenerateName(target.getMetadata().getName() + ".")
                  .endMetadata()
                  .withInvolvedObject(
                      new ObjectReferenceBuilder()
                          .withApiVersion(target.getApiVersion())
                          .withKind(target.getKind())
                          .withName(target.getMetadata().getName())
                          .withNamespace(target.getMetadata().getNamespace())
                          .withUid(target.getMetadata().getUid())
                          .build())
                  .withType(type)
                  .withReason(reason)
                  .withMessage(message.length() > 1000 ? message.substring(0, 1000) : message)
                  .withNewSource(COMPONENT, null)
                  .withReportingComponent(COMPONENT)
                  .withFirstTimestamp(now)
                  .withLastTimestamp(now)
                  .withCount(1)
                  .build())
          .create();
    } catch (RuntimeException e) {
      LOG.debugf(
          "event %s on %s not recorded: %s",
          reason, target.getMetadata().getName(), e.getMessage());
    }
  }
}
