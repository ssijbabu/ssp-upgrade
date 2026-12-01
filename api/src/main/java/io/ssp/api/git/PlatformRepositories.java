package io.ssp.api.git;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/**
 * SSP's own repositories by role (ADR-015 decision 3): fleet, platform and releases, each on a
 * named {@link GitHost}, with the approval rules and how production checks what it applies. One per
 * stack, named {@code default}; cluster-scoped.
 */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("PlatformRepositories")
@Singular("platformrepositories")
@Plural("platformrepositories")
public class PlatformRepositories
    extends CustomResource<PlatformRepositoriesSpec, PlatformRepositoriesStatus> {

  /** The one object a stack reads. */
  public static final String NAME = "default";
}
