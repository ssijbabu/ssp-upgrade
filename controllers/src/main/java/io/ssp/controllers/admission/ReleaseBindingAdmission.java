package io.ssp.controllers.admission;

import io.fabric8.kubernetes.api.model.StatusBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionRequest;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponse;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponseBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReview;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReviewBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBinding;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.function.BiFunction;
import org.jboss.logging.Logger;

/**
 * Validating admission webhook for {@code ReleaseBinding} (plan week 8): refuses overrides that do
 * not fit the release the binding runs ({@link OverrideRules}). A binding whose release does not
 * exist yet is let through; its status reports it.
 */
@ApplicationScoped
@Path("/admission/releasebindings")
public class ReleaseBindingAdmission {

  private static final Logger LOG = Logger.getLogger(ReleaseBindingAdmission.class);

  private final KubernetesSerialization serialization;
  private final BiFunction<String, String, ComponentRelease> releases;
  private final BiFunction<String, String, Component> components;
  private final java.util.function.Supplier<List<io.ssp.api.v1alpha1.PromotionPath>> paths;
  private final java.util.function.Function<String, List<ReleaseBinding>> bindingsIn;

  @Inject
  public ReleaseBindingAdmission(KubernetesClient client) {
    this(
        client.getKubernetesSerialization(),
        (ns, name) -> client.resources(ComponentRelease.class).inNamespace(ns).withName(name).get(),
        (ns, name) -> client.resources(Component.class).inNamespace(ns).withName(name).get(),
        () -> client.resources(io.ssp.api.v1alpha1.PromotionPath.class).list().getItems(),
        ns -> client.resources(ReleaseBinding.class).inNamespace(ns).list().getItems());
  }

  ReleaseBindingAdmission(
      KubernetesSerialization serialization,
      BiFunction<String, String, ComponentRelease> releases,
      BiFunction<String, String, Component> components,
      java.util.function.Supplier<List<io.ssp.api.v1alpha1.PromotionPath>> paths,
      java.util.function.Function<String, List<ReleaseBinding>> bindingsIn) {
    this.serialization = serialization;
    this.releases = releases;
    this.components = components;
    this.paths = paths;
    this.bindingsIn = bindingsIn;
  }

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public String review(String body) {
    AdmissionReview review = serialization.unmarshal(body, AdmissionReview.class);
    AdmissionResponse response = decide(review.getRequest());
    return serialization.asJson(
        new AdmissionReviewBuilder()
            .withApiVersion(review.getApiVersion())
            .withKind("AdmissionReview")
            .withResponse(response)
            .build());
  }

  AdmissionResponse decide(AdmissionRequest request) {
    AdmissionResponseBuilder response = new AdmissionResponseBuilder().withUid(request.getUid());
    if ("DELETE".equals(request.getOperation())) {
      return response.withAllowed(true).build();
    }
    ReleaseBinding b = serialization.convertValue(request.getObject(), ReleaseBinding.class);
    String ns = request.getNamespace();
    List<String> problems = new java.util.ArrayList<>();
    ReleaseBinding old =
        "UPDATE".equals(request.getOperation())
            ? serialization.convertValue(request.getOldObject(), ReleaseBinding.class)
            : null;
    if (PromotionRules.releaseChanged(old, b)) {
      problems.addAll(PromotionRules.validate(b, paths.get(), bindingsIn.apply(ns), old));
    }
    String releaseName = b.getSpec().release;
    if (releaseName == null && b.getSpec().component != null) {
      Component c = components.apply(ns, b.getSpec().component);
      releaseName = c == null || c.getStatus() == null ? null : c.getStatus().latestRelease;
    }
    ComponentRelease release = releaseName == null ? null : releases.apply(ns, releaseName);
    if (release != null) {
      problems.addAll(OverrideRules.validate(release, b.getSpec().overrides));
    }
    if (problems.isEmpty()) {
      return response.withAllowed(true).build();
    }
    String message = String.join("; ", problems);
    LOG.infof(
        "refused %s of ReleaseBinding %s/%s: %s",
        request.getOperation(), ns, request.getName(), message);
    return response
        .withAllowed(false)
        .withStatus(
            new StatusBuilder().withCode(422).withReason("Invalid").withMessage(message).build())
        .build();
  }
}
