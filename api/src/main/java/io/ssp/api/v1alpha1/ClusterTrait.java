package io.ssp.api.v1alpha1;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.ShortNames;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * Optional behaviour a component can add: objects the trait creates and JSON patches to objects the
 * component type rendered.
 *
 * <p>Cluster-scoped. OpenChoreo equivalent: {@code ClusterTrait} (same shape).
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("ClusterTrait")
@Singular("clustertrait")
@Plural("clustertraits")
@ShortNames("ctrait")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ClusterTrait extends CustomResource<ClusterTraitSpec, Void> {}
