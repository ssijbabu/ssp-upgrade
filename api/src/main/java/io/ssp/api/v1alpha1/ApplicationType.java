package io.ssp.api.v1alpha1;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * Renders an application's namespace on each cluster it may run on: the namespace, its executor
 * ServiceAccount and Role, quota, limit range, network policy and Pod Security labels.
 *
 * <p>Cluster-scoped. OpenChoreo equivalent: {@code ClusterProjectType}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("ApplicationType")
@Singular("applicationtype")
@Plural("applicationtypes")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ApplicationType extends CustomResource<ApplicationTypeSpec, Void> {}
