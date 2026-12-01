package io.ssp.api.git;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/**
 * One Git host the stack uses (ADR-015 decision 2): how SSP and Flux reach it, and which teams may
 * keep application repositories there. Cluster-scoped; a stack has as many as it has hosts. The
 * provider module named by {@code spec.provider} serves it and writes its status.
 */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("GitHost")
@Singular("githost")
@Plural("githosts")
public class GitHost extends CustomResource<GitHostSpec, GitHostStatus> {}
