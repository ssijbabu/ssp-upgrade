package io.ssp.api.modules;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/**
 * A module service core calls while it freezes or renders a release (ADR-013 contract 6).
 * Cluster-scoped.
 */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("RenderHook")
@Singular("renderhook")
@Plural("renderhooks")
@io.fabric8.crd.generator.annotation.AdditionalPrinterColumn(
    name = "Phase",
    jsonPath = ".spec.phase")
public class RenderHook extends CustomResource<RenderHookSpec, Void> {}
