package io.ssp.modules.networking.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.generator.annotation.Required;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.modules.networking.Sections;

/**
 * The gateways of one environment (ADR-013 contract 2), which were {@code Environment.spec.gateway}
 * and {@code internalGateway} in v1beta1. Cluster-scoped.
 */
@Group("networking.ssp.io")
@Version("v1")
@Kind("EnvironmentGateway")
@Singular("environmentgateway")
@Plural("environmentgateways")
public class EnvironmentGateway
    extends CustomResource<EnvironmentGateway.Spec, io.ssp.api.v1alpha1.BasicStatus> {

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Spec {
    @Required public TargetRef targetRef;

    /** Gateway that external endpoints attach to. */
    public Sections.Gateway gateway;

    /** Gateway for internal endpoints: reachable from every cluster of the environment. */
    public Sections.Gateway internalGateway;
  }

  public static class TargetRef {
    public String group = "ssp.io";
    public String kind = "Environment";
    @Required public String name;
  }
}
