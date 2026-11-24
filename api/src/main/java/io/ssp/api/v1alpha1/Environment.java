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
 * An environment such as {@code dv}, {@code te} or {@code pr}: its stack, whether it is production,
 * and which clusters belong to it.
 *
 * <p>Cluster-scoped. OpenChoreo equivalent: {@code Environment}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("Environment")
@Singular("environment")
@Plural("environments")
@ShortNames("sspenv")
@AdditionalPrinterColumn(name = "Stack", jsonPath = ".spec.stack")
@AdditionalPrinterColumn(
    name = "Production",
    jsonPath = ".spec.production",
    type = AdditionalPrinterColumn.Type.BOOLEAN)
@AdditionalPrinterColumn(name = "Clusters", jsonPath = ".status.clusters")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class Environment extends CustomResource<EnvironmentSpec, EnvironmentStatus> {
  @Override
  protected EnvironmentStatus initStatus() {
    return new EnvironmentStatus();
  }
}
