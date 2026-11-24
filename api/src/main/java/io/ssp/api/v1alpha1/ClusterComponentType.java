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
 * A component type published by platform engineers: parameter schemas, CEL validation rules,
 * resource templates, embedded and allowed traits.
 *
 * <p>Cluster-scoped. OpenChoreo equivalent: {@code ClusterComponentType} (same shape).
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("ClusterComponentType")
@Singular("clustercomponenttype")
@Plural("clustercomponenttypes")
@ShortNames("cct")
@AdditionalPrinterColumn(name = "Workload", jsonPath = ".spec.workloadType")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ClusterComponentType extends CustomResource<ClusterComponentTypeSpec, Void> {}
