package io.ssp.api.modules;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/** The schema of one module section on one core kind (ADR-013 contract 1). Cluster-scoped. */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("ExtensionSchema")
@Singular("extensionschema")
@Plural("extensionschemas")
@io.fabric8.crd.generator.annotation.AdditionalPrinterColumn(name = "Kind", jsonPath = ".spec.kind")
@io.fabric8.crd.generator.annotation.AdditionalPrinterColumn(
    name = "Section",
    jsonPath = ".spec.section")
public class ExtensionSchema extends CustomResource<ExtensionSchemaSpec, Void> {}
