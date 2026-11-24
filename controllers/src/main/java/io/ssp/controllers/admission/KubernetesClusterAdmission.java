package io.ssp.controllers.admission;

import io.fabric8.kubernetes.api.model.StatusBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionRequest;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponse;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponseBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReview;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReviewBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.ssp.api.v1alpha1.ClusterType;
import io.ssp.api.v1alpha1.KubernetesCluster;
import io.ssp.controllers.cluster.ClusterRequestRules;
import io.ssp.controllers.registration.ApplicationPlacements;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Validating admission webhook for {@code KubernetesCluster}.
 *
 * <p>It checks the request against its {@link ClusterType} ({@link ClusterRequestRules}) and, when
 * {@code ssp.admission.cluster-writers} is set, that only those users (normally the Flux service
 * account that applies {@code fleet-np}) create, change or delete cluster requests.
 */
@ApplicationScoped
@Path("/admission/kubernetesclusters")
public class KubernetesClusterAdmission {

  private static final Logger LOG = Logger.getLogger(KubernetesClusterAdmission.class);

  private final KubernetesSerialization serialization;
  private final Function<String, ClusterType> types;
  private final List<String> allowedWriters;
  private final Function<String, List<String>> applicationsOn;

  @Inject
  public KubernetesClusterAdmission(
      KubernetesClient client,
      @ConfigProperty(name = "ssp.admission.cluster-writers")
          Optional<List<String>> allowedWriters) {
    this(
        client.getKubernetesSerialization(),
        name -> client.resources(ClusterType.class).withName(name).get(),
        allowedWriters.orElse(List.of()),
        name -> ApplicationPlacements.on(client, name));
  }

  KubernetesClusterAdmission(
      KubernetesSerialization serialization,
      Function<String, ClusterType> types,
      List<String> allowedWriters,
      Function<String, List<String>> applicationsOn) {
    this.serialization = serialization;
    this.types = types;
    this.applicationsOn = applicationsOn;
    this.allowedWriters =
        allowedWriters.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
  }

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public String review(String body) {
    AdmissionReview review = serialization.unmarshal(body, AdmissionReview.class);
    AdmissionRequest request = review.getRequest();
    AdmissionResponse response = decide(request);
    AdmissionReview reply =
        new AdmissionReviewBuilder()
            .withApiVersion(review.getApiVersion())
            .withKind("AdmissionReview")
            .withResponse(response)
            .build();
    return serialization.asJson(reply);
  }

  AdmissionResponse decide(AdmissionRequest request) {
    List<String> problems = new ArrayList<>();
    String user = request.getUserInfo() == null ? null : request.getUserInfo().getUsername();
    if (!allowedWriters.isEmpty() && !allowedWriters.contains(user)) {
      problems.add(
          "cluster requests are changed through Git; user "
              + user
              + " may not "
              + request.getOperation().toLowerCase()
              + " them directly");
    }

    if ("DELETE".equals(request.getOperation())) {
      List<String> placed = applicationsOn.apply(request.getName());
      if (!placed.isEmpty()) {
        problems.add(
            "applications are still placed on this cluster: "
                + String.join(", ", placed)
                + "; move them first");
      }
    } else {
      KubernetesCluster cluster =
          serialization.convertValue(request.getObject(), KubernetesCluster.class);
      KubernetesCluster old =
          "UPDATE".equals(request.getOperation())
              ? serialization.convertValue(request.getOldObject(), KubernetesCluster.class)
              : null;
      if (old == null || specChanged(old, cluster)) {
        ClusterType type = types.apply(cluster.getSpec().getType());
        problems.addAll(ClusterRequestRules.validate(cluster, type, old));
      }
    }

    AdmissionResponseBuilder response = new AdmissionResponseBuilder().withUid(request.getUid());
    if (problems.isEmpty()) {
      return response.withAllowed(true).build();
    }
    String message = String.join("; ", problems);
    LOG.infof(
        "refused %s of KubernetesCluster %s by %s: %s",
        request.getOperation(), request.getName(), user, message);
    return response
        .withAllowed(false)
        .withStatus(
            new StatusBuilder().withCode(422).withReason("Invalid").withMessage(message).build())
        .build();
  }

  /** Metadata-only changes (finalizers, labels) do not need the request rules checked again. */
  private boolean specChanged(KubernetesCluster old, KubernetesCluster current) {
    return !serialization.asJson(old.getSpec()).equals(serialization.asJson(current.getSpec()));
  }
}
