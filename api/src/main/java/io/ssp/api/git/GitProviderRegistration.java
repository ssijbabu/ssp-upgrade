package io.ssp.api.git;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/**
 * A provider module's announcement that it serves the Git host contract for one provider (ADR-015
 * decision 1). Named after the provider; core, modules and the portal call the contract at the
 * service it names. Cluster-scoped, written by the provider module.
 */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("GitProviderRegistration")
@Singular("gitproviderregistration")
@Plural("gitproviderregistrations")
public class GitProviderRegistration extends CustomResource<GitProviderRegistration.Spec, Void> {

  public static class Spec {
    @io.fabric8.generator.annotation.Required public String module;

    @io.fabric8.generator.annotation.Required
    @io.fabric8.generator.annotation.Pattern("^(gitea|github|gitlab|azure-devops)$")
    public String provider;

    @io.fabric8.generator.annotation.Required public Service service;
  }

  public static class Service {
    @io.fabric8.generator.annotation.Required public String namespace;
    @io.fabric8.generator.annotation.Required public String name;
    public int port = 8080;
  }
}
