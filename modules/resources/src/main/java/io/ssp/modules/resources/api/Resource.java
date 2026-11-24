package io.ssp.modules.resources.api;

import io.ssp.api.v1alpha1.*;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.api.model.Namespaced;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.ShortNames;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * A team's instance of a {@link ClusterResourceType} in one environment (plan week 20), for example
 * the orders database in dv. SSP delivers it to the application's clusters in that environment;
 * workloads that use it wait until it is ready and receive its outputs.
 */
@Group("resources.ssp.io")
@Version(Constants.VERSION)
@Kind("Resource")
@Singular("resource")
@Plural("resources")
@ShortNames("res")
@AdditionalPrinterColumn(
    name = "Type",
    jsonPath = ".spec.type",
    type = AdditionalPrinterColumn.Type.STRING)
@AdditionalPrinterColumn(
    name = "Env",
    jsonPath = ".spec.environment",
    type = AdditionalPrinterColumn.Type.STRING)
@AdditionalPrinterColumn(
    name = "Ready",
    jsonPath = ".status.conditions[?(@.type==\"Ready\")].status",
    type = AdditionalPrinterColumn.Type.STRING)
public class Resource extends CustomResource<ResourceSpec, ResourceStatus> implements Namespaced {}
