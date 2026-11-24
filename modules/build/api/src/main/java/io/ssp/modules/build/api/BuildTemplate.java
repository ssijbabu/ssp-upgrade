package io.ssp.modules.build.api;

import io.ssp.api.v1alpha1.*;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.ShortNames;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * How to build an image (plan week 10): an Argo {@code Workflow}, with {@code ${...}} expressions,
 * that runs on the build cluster. Published by platform engineers in the {@code platform}
 * repository.
 *
 * <p>Cluster-scoped. OpenChoreo equivalent: {@code ClusterWorkflow}.
 */
@Group("build.ssp.io")
@Version(Constants.VERSION)
@Kind("BuildTemplate")
@Singular("buildtemplate")
@Plural("buildtemplates")
@ShortNames("btpl")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class BuildTemplate extends CustomResource<BuildTemplateSpec, Void> {}
