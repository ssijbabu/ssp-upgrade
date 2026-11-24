package io.ssp.modules.production.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.generator.annotation.Required;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * On np: how to reach production (ADR-009): the pr hub (read-only), and the repository releases are
 * exported to. Cluster-scoped, one per hub (named {@code production}).
 */
@Group("production.ssp.io")
@Version("v1")
@Kind("ProductionLink")
@Singular("productionlink")
@Plural("productionlinks")
public class ProductionLink extends CustomResource<ProductionLink.Spec, Void> {

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Spec {
    @Required public Hub hub;
    @Required public Git git;
    public String environment = "pr";
  }

  public static class Hub {
    /** Secret (namespace/name, key "value") with a read-only kubeconfig of the pr hub. */
    @Required public String kubeconfigSecret;
  }

  public static class Git {
    @Required public String url;
    @Required public String org;
    public String releasesRepository = "releases-pr";

    /** Secret (namespace/name, key "token") with a Git host token that may open pull requests. */
    @Required public String tokenSecret;
  }
}
