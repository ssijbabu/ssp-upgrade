package io.ssp.modules.clusters.api;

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
 * A kind of cluster that teams can request: the provider, the Cluster API {@code ClusterClass},
 * allowed Kubernetes versions, sizes, environments and add-ons. Written by platform engineers in
 * the {@code platform} repository.
 *
 * <p>Cluster-scoped: it does not implement {@link Namespaced}.
 */
@Group("clusters.ssp.io")
@Version(Constants.VERSION)
@Kind("ClusterType")
@Singular("clustertype")
@Plural("clustertypes")
@ShortNames("ct")
@AdditionalPrinterColumn(name = "Provider", jsonPath = ".spec.provider")
@AdditionalPrinterColumn(name = "Class", jsonPath = ".spec.clusterClass.name")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ClusterType extends CustomResource<ClusterTypeSpec, Void> {}
