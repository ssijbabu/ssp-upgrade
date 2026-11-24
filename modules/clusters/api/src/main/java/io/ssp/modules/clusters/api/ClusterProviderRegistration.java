package io.ssp.modules.clusters.api;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/**
 * A provider module's announcement that it serves one {@link Provider} (ADR-013 contract 7). The
 * clusters controller calls the provider API at the service it names. Cluster-scoped, created by
 * the provider module's chart.
 */
@Group("clusters.ssp.io")
@Version(Constants.VERSION)
@Kind("ClusterProviderRegistration")
@Singular("clusterproviderregistration")
@Plural("clusterproviderregistrations")
public class ClusterProviderRegistration
    extends CustomResource<ClusterProviderRegistration.Spec, Void> {

  public static class Spec {
    @io.fabric8.generator.annotation.Required public String module;

    @io.fabric8.generator.annotation.Required
    @io.fabric8.generator.annotation.Pattern("^(local|aks|vks)$")
    public String provider;

    @io.fabric8.generator.annotation.Required public Service service;

    public java.util.List<String> capabilities =
        new java.util.ArrayList<>(java.util.List.of("create", "scale", "upgrade", "delete"));
  }

  public static class Service {
    @io.fabric8.generator.annotation.Required public String namespace;
    @io.fabric8.generator.annotation.Required public String name;
    public int port = 8080;
  }
}
