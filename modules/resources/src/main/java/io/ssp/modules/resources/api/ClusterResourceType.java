package io.ssp.modules.resources.api;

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
 * Infrastructure a team can request (plan week 20), for example {@code postgres}: the objects SSP
 * delivers to the application's clusters in an environment (locally a StatefulSet; in Azure an
 * Azure Service Operator resource), when it counts as ready, and the outputs callers receive.
 *
 * <p>Cluster-scoped, written by platform engineers.
 */
@Group("resources.ssp.io")
@Version(Constants.VERSION)
@Kind("ClusterResourceType")
@Singular("clusterresourcetype")
@Plural("clusterresourcetypes")
@ShortNames("crt")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ClusterResourceType extends CustomResource<ClusterResourceTypeSpec, Void> {}
