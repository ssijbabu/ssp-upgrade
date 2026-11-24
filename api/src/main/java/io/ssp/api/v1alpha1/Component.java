package io.ssp.api.v1alpha1;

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
 * One deployable part of an application: its type, parameters, traits and build. Lives in {@code
 * app-<application>}.
 *
 * <p>OpenChoreo equivalent: {@code Component}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("Component")
@Singular("component")
@Plural("components")
@ShortNames("comp")
@AdditionalPrinterColumn(name = "Type", jsonPath = ".spec.type")
@AdditionalPrinterColumn(name = "Latest Release", jsonPath = ".status.latestRelease")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class Component extends CustomResource<ComponentSpec, ComponentStatus>
    implements Namespaced {
  @Override
  protected ComponentStatus initStatus() {
    return new ComponentStatus();
  }
}
