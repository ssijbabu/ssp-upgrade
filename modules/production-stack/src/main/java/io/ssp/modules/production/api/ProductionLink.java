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
 * On np: how to reach production (ADR-009): the pr hub (read-only). Releases are exported to the
 * releases repository of PlatformRepositories, on its Git host (ADR-015). Cluster-scoped, one per
 * hub (named {@code production}).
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

    /** Ignored since ADR-015: the releases repository is PlatformRepositories' releases role. */
    public Git git;

    public String environment = "pr";
  }

  public static class Hub {
    /** Secret (namespace/name, key "value") with a read-only kubeconfig of the pr hub. */
    @Required public String kubeconfigSecret;
  }

  /** Before ADR-015: where releases were exported. Kept so existing objects stay valid. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Git {
    public String url;
    public String org;
    public String releasesRepository;
    public String tokenSecret;
  }
}
