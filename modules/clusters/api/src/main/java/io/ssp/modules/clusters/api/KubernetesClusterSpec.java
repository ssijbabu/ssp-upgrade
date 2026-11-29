package io.ssp.modules.clusters.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.ValidationRule;
import io.ssp.api.v1alpha1.*;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value =
        "self.type == oldSelf.type && self.team == oldSelf.team"
            + " && self.environment == oldSelf.environment && self.stack == oldSelf.stack",
    message = "type, team, environment and stack cannot change after creation")
public class KubernetesClusterSpec {

  /** DNS label: lowercase letters, digits and dashes. */
  public static final String DNS_LABEL = Constants.DNS_LABEL;

  public static final String VERSION_PATTERN = "^v[0-9]+\\.[0-9]+\\.[0-9]+$";

  @Required
  @JsonPropertyDescription("The ClusterType to create this cluster from.")
  private String type;

  @Required
  @Pattern(DNS_LABEL)
  @JsonPropertyDescription("Owning team, or \"shared\" for a shared cluster, or \"platform\".")
  private String team;

  @Required
  @Pattern(DNS_LABEL)
  @JsonPropertyDescription("Environment, for example dv, te or pr.")
  private String environment;

  @Default("np")
  @Pattern("^(np|pr)$")
  @JsonPropertyDescription("Stack: np (non-production) or pr (production).")
  private String stack = "np";

  @Default("small")
  @Pattern(DNS_LABEL)
  @JsonPropertyDescription("A size defined by the ClusterType.")
  private String size = "small";

  @Pattern("^(application|build|observe)$")
  @JsonPropertyDescription(
      "What the cluster is for: application (default), build or observe. Platform clusters only;"
          + " labelled ssp.io/plane.")
  private String plane;

  public String getPlane() {
    return plane == null ? "application" : plane;
  }

  public void setPlane(String plane) {
    this.plane = plane;
  }

  @Required
  @Pattern(VERSION_PATTERN)
  @JsonPropertyDescription("Kubernetes version; must be one the ClusterType allows.")
  private String version;

  @JsonPropertyDescription(
      "Whether OCM accepts the cluster. A request starts with false: the cluster is built and its"
          + " agent connects, but it joins only after a second pull request sets true. Setting"
          + " false later cuts the cluster off. Not set (clusters from before this field):"
          + " accepted.")
  private Boolean accepted;

  public Boolean getAccepted() {
    return accepted;
  }

  public void setAccepted(Boolean accepted) {
    this.accepted = accepted;
  }

  /** False only when acceptance was asked for and not given yet (or taken back). */
  public boolean accepted() {
    return !Boolean.FALSE.equals(accepted);
  }

  public String getType() {
    return type;
  }

  public void setType(String type) {
    this.type = type;
  }

  public String getTeam() {
    return team;
  }

  public void setTeam(String team) {
    this.team = team;
  }

  public String getEnvironment() {
    return environment;
  }

  public void setEnvironment(String environment) {
    this.environment = environment;
  }

  public String getStack() {
    return stack;
  }

  public void setStack(String stack) {
    this.stack = stack;
  }

  public String getSize() {
    return size;
  }

  public void setSize(String size) {
    this.size = size;
  }

  public String getVersion() {
    return version;
  }

  public void setVersion(String version) {
    this.version = version;
  }
}
