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
 * Onboards an application: its owning team, its {@link ApplicationType} and the cluster sets it may
 * run on. SSP creates the hub namespace {@code app-<name>} for it. Written by platform engineers in
 * the stack's folder of the {@code fleet} repository ({@code np/} or {@code pr/}, ADR-015).
 *
 * <p>Cluster-scoped. OpenChoreo equivalent: {@code Project}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("Application")
@Singular("application")
@Plural("applications")
@ShortNames("sspapp")
@AdditionalPrinterColumn(name = "Team", jsonPath = ".spec.owner.team")
@AdditionalPrinterColumn(name = "Type", jsonPath = ".spec.type")
@AdditionalPrinterColumn(name = "Namespace", jsonPath = ".status.namespace")
@AdditionalPrinterColumn(
    name = "Ready",
    jsonPath = ".status.conditions[?(@.type==\"Ready\")].status")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class Application extends CustomResource<ApplicationSpec, ApplicationStatus> {
  @Override
  protected ApplicationStatus initStatus() {
    return new ApplicationStatus();
  }
}
