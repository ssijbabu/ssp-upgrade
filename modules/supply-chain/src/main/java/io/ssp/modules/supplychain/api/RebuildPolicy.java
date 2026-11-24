package io.ssp.modules.supplychain.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.generator.annotation.Required;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * Production rebuilds for one environment (ADR-009 point 4, now ADR-013 contract 2): images are
 * rebuilt from the release's recorded commit on this stack's build cluster, and the rebuilt image
 * runs. Was {@code Environment.spec.rebuild} in v1beta1.
 */
@Group("supplychain.ssp.io")
@Version("v1")
@Kind("RebuildPolicy")
@Singular("rebuildpolicy")
@Plural("rebuildpolicies")
public class RebuildPolicy
    extends CustomResource<RebuildPolicy.Spec, io.ssp.api.v1alpha1.BasicStatus> {

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Spec {
    @Required public TargetRef targetRef;

    /**
     * Hold the binding when the rebuilt digest differs from the exported one (default false:
     * report).
     */
    public boolean requireReproducible;
  }

  public static class TargetRef {
    public String group = "ssp.io";
    public String kind = "Environment";
    @Required public String name;
  }
}
