package io.ssp.core.admission;

import io.fabric8.kubernetes.api.model.StatusBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionRequest;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponse;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponseBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReview;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReviewBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.ssp.api.git.GitHost;
import io.ssp.api.v1alpha1.Application;
import io.ssp.sdk.git.GitHosts;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.jboss.logging.Logger;

/**
 * Validating admission for {@code Application} (ADR-015 decision 4): an application's repository
 * must be on one of the stack's Git hosts, and on a host open to its team. A stack without any
 * GitHost (before ADR-015) checks nothing.
 */
@ApplicationScoped
@Path("/admission/applications")
public class ApplicationAdmission {

  private static final Logger LOG = Logger.getLogger(ApplicationAdmission.class);

  private final KubernetesSerialization serialization;
  private final Supplier<List<GitHost>> hosts;

  @Inject
  public ApplicationAdmission(KubernetesClient client) {
    this(
        client.getKubernetesSerialization(),
        () -> client.resources(GitHost.class).list().getItems());
  }

  ApplicationAdmission(KubernetesSerialization serialization, Supplier<List<GitHost>> hosts) {
    this.serialization = serialization;
    this.hosts = hosts;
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
    Application app = serialization.convertValue(request.getObject(), Application.class);
    List<String> problems = problems(app, hosts.get());
    if (problems.isEmpty()) {
      return response.withAllowed(true).build();
    }
    String message = String.join("; ", problems);
    LOG.infof(
        "refused %s of Application %s: %s", request.getOperation(), request.getName(), message);
    return response
        .withAllowed(false)
        .withStatus(
            new StatusBuilder().withCode(422).withReason("Invalid").withMessage(message).build())
        .build();
  }

  /** Pure: what is wrong with the application's repository, given the stack's hosts. */
  static List<String> problems(Application app, List<GitHost> hosts) {
    List<String> out = new ArrayList<>();
    if (app.getSpec() == null
        || app.getSpec().repository == null
        || app.getSpec().repository.url == null
        || hosts.isEmpty()) {
      return out;
    }
    var repo = app.getSpec().repository;
    GitHosts all = new GitHosts(hosts, null);
    if (repo.host != null && all.host(repo.host).isEmpty()) {
      out.add("spec.repository.host: no GitHost " + repo.host);
      return out;
    }
    var ref = all.forUrl(repo.url, repo.branch, repo.host);
    if (ref.isEmpty()) {
      out.add(
          "spec.repository.url: "
              + repo.url
              + " is on none of this stack's Git hosts ("
              + String.join(", ", hosts.stream().map(h -> h.getSpec().url).sorted().toList())
              + ")");
      return out;
    }
    GitHost host = all.host(ref.get().host()).orElseThrow();
    String team = app.getSpec().owner == null ? null : app.getSpec().owner.team;
    if (team != null && !GitHosts.allows(host, team)) {
      out.add(
          "spec.repository.url: team "
              + team
              + " may not keep applications on Git host "
              + host.getMetadata().getName()
              + " (its spec.applications.teams)");
    }
    return out;
  }
}
