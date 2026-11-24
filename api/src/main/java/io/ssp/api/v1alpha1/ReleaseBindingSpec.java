package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Min;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "self.environment == oldSelf.environment",
    message = "environment cannot change; create a binding for the other environment")
@ValidationRule(
    value = "has(self.component) || has(self.release)",
    message = "set release (a fixed ComponentRelease) or component (follow its latest release)")
@ValidationRule(
    value =
        "has(self.component) == has(oldSelf.component) && (!has(self.component) || self.component == oldSelf.component)",
    message = "component cannot change; create a binding for the other component")
public class ReleaseBindingSpec {

  @Required
  @Pattern(KubernetesClusterSpec.DNS_LABEL)
  public String environment;

  @Pattern("^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?$")
  @JsonPropertyDescription(
      "The Component. Without release, the binding follows the component's latest release"
          + " (typical for dv); with release, it must be that component's.")
  public String component;

  @JsonPropertyDescription("The ComponentRelease to run. Promotions pin a release.")
  public String release;

  public Overrides overrides;

  public Rollout rollout;

  @JsonPropertyDescription(
      "Canary (plan week 18): a second release runs beside spec.release and takes canaryWeight"
          + " percent of the traffic through the gateways. Remove it to end the canary; pin the"
          + " canary's release to promote it.")
  public Traffic traffic;

  @io.fabric8.generator.annotation.Pattern("^[a-z0-9]([-a-z0-9]{0,18}[a-z0-9])?$")
  @JsonPropertyDescription(
      "Release line (plan week 21): several releases of a component in one environment, each in"
          + " its own binding with its own line; it runs as <component>-<line>.")
  public String line;

  @JsonPropertyDescription(
      "Adoption (plan week 21, P6): bind read-only to workloads that already run in an existing"
          + " namespace. SSP changes nothing there; it reports their health.")
  public Adopt adopt;

  /** An existing namespace to adopt read-only. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Adopt {
    @io.fabric8.generator.annotation.Required
    @JsonPropertyDescription("The namespace on the clusters where the workload already runs.")
    public String namespace;
  }

  @Default("Active")
  @Pattern("^(Active|Undeploy)$")
  @JsonPropertyDescription("Active runs the release; Undeploy removes it from the clusters.")
  public String state = "Active";

  /** A weighted split between the binding's release and a canary release. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Traffic {
    @io.fabric8.generator.annotation.Required
    @JsonPropertyDescription("The ComponentRelease that runs as the canary.")
    public String canaryRelease;

    @io.fabric8.generator.annotation.Required
    @io.fabric8.generator.annotation.Min(0)
    @io.fabric8.generator.annotation.Max(100)
    @JsonPropertyDescription("Percent of the gateway traffic the canary takes.")
    public Integer canaryWeight;
  }

  /** Per-environment values. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Overrides {
    @PreserveUnknownFields
    @JsonPropertyDescription("Values for the component type's environmentConfigs schema.")
    public JsonNode parameters;

    @JsonPropertyDescription("Per-environment values for each trait, by instance name.")
    @PreserveUnknownFields
    public Map<String, JsonNode> traits;

    @Size(max = 128)
    public List<WorkloadSpec.EnvVar> env = new ArrayList<>();

    @Size(max = 32)
    @JsonPropertyDescription("Files added to, or replacing (by name) those of, the workload.")
    public List<WorkloadSpec.File> files = new ArrayList<>();
  }

  /** How the release reaches the environment's clusters (OCM rollout strategy). */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Rollout {
    @Default("All")
    @Pattern("^(All|Progressive|ProgressivePerGroup)$")
    public String type = "All";

    public Progressive progressive;
  }

  /** Settings for a progressive rollout. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Progressive {
    @Min(1)
    public Integer maxConcurrency;

    @JsonPropertyDescription("How long a cluster must stay healthy before the next one starts.")
    public String minSuccessTime;
  }
}
