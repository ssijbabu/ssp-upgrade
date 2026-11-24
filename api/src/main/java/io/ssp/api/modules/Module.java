package io.ssp.api.modules;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/** A module enabled on this hub, from the platform repository (ADR-012). Cluster-scoped. */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("Module")
@Singular("module")
@Plural("modules")
@io.fabric8.crd.generator.annotation.AdditionalPrinterColumn(
    name = "Version",
    jsonPath = ".spec.source.version")
@io.fabric8.crd.generator.annotation.AdditionalPrinterColumn(
    name = "Phase",
    jsonPath = ".status.phase")
public class Module extends CustomResource<ModuleSpec, ModuleStatus> {
  @Override
  protected ModuleStatus initStatus() {
    return new ModuleStatus();
  }
}
