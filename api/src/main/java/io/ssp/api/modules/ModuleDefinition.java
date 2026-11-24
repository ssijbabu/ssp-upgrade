package io.ssp.api.modules;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/** What a module brings, by plane (ADR-011): the module.yaml of its package. Cluster-scoped. */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("ModuleDefinition")
@Singular("moduledefinition")
@Plural("moduledefinitions")
@io.fabric8.crd.generator.annotation.AdditionalPrinterColumn(
    name = "Version",
    jsonPath = ".spec.version")
public class ModuleDefinition extends CustomResource<ModuleDefinitionSpec, Void> {}
