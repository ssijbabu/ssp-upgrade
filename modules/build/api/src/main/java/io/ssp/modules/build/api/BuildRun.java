package io.ssp.modules.build.api;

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
 * One build of a component at one commit (plan week 10). Created by SSP when the application's
 * repository moves, or by the team ({@code kubectl ssp build run}). Lives in {@code
 * app-<application>}.
 *
 * <p>OpenChoreo equivalent: {@code WorkflowRun}.
 */
@Group("build.ssp.io")
@Version(Constants.VERSION)
@Kind("BuildRun")
@Singular("buildrun")
@Plural("buildruns")
@ShortNames("br")
@AdditionalPrinterColumn(name = "Component", jsonPath = ".spec.component")
@AdditionalPrinterColumn(name = "Revision", jsonPath = ".spec.revision")
@AdditionalPrinterColumn(name = "Phase", jsonPath = ".status.phase")
@AdditionalPrinterColumn(name = "Image", jsonPath = ".status.image", priority = 1)
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class BuildRun extends CustomResource<BuildRunSpec, BuildRunStatus> implements Namespaced {

  @Override
  protected BuildRunStatus initStatus() {
    return new BuildRunStatus();
  }
}
