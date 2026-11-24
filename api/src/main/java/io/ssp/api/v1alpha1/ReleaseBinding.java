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
 * Binds a {@link ComponentRelease} to an environment, with per-environment overrides, a rollout
 * strategy and a state. Lives in {@code app-<application>}.
 *
 * <p>OpenChoreo equivalent: {@code ReleaseBinding}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("ReleaseBinding")
@Singular("releasebinding")
@Plural("releasebindings")
@ShortNames("rb")
@AdditionalPrinterColumn(name = "Env", jsonPath = ".spec.environment")
@AdditionalPrinterColumn(name = "Release", jsonPath = ".status.release")
@AdditionalPrinterColumn(name = "State", jsonPath = ".spec.state")
@AdditionalPrinterColumn(
    name = "Ready",
    jsonPath = ".status.conditions[?(@.type==\"Ready\")].status")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ReleaseBinding extends CustomResource<ReleaseBindingSpec, ReleaseBindingStatus>
    implements Namespaced {
  @Override
  protected ReleaseBindingStatus initStatus() {
    return new ReleaseBindingStatus();
  }
}
