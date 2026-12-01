package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "self.owner.team == oldSelf.owner.team",
    message = "owner.team cannot change; onboard a new application instead")
public class ApplicationSpec {

  @Required public Owner owner;

  @Default("standard")
  @Pattern(Constants.DNS_LABEL)
  @JsonPropertyDescription(
      "The ApplicationType that renders the application's namespace on each cluster.")
  public String type = "standard";

  @JsonPropertyDescription(
      "Cluster sets the application may run on, for example team-payments or shared-te.")
  @Size(max = 32)
  public List<String> clusterSets = new ArrayList<>();

  @JsonPropertyDescription(
      "The application's repository. SSP lets Flux apply its deploy folder into app-<name>, and"
          + " nowhere else.")
  public Repository repository;

  /** Where the application's deploy files are. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Repository {
    @Required
    @JsonPropertyDescription(
        "Git URL that Flux on the hub can read, for example http://gitea/ssp/checkout.git")
    public String url;

    @Default("main")
    public String branch = "main";

    @Default("./deploy")
    @JsonPropertyDescription("Folder with components/ and bindings/<env>/.")
    public String path = "./deploy";

    @Pattern(Constants.DNS_LABEL)
    @JsonPropertyDescription(
        "The GitHost the repository is on (ADR-015). Default: the host whose url is the longest"
            + " prefix of url; name it only when hosts' URLs overlap.")
    public String host;
  }

  /** The team that owns the application and the groups that act for it. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Owner {
    @Required
    @Pattern(Constants.DNS_LABEL)
    public String team;

    @JsonPropertyDescription(
        "Identity-provider groups (Entra ID) whose members may write the app namespace.")
    @Size(max = 32)
    public List<String> groups = new ArrayList<>();
  }

  @io.fabric8.generator.annotation.Size(max = 32)
  @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "Settings of modules, one section per module (ADR-013), validated against the module's ExtensionSchema; a section of a module that is not enabled is refused.")
  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  public java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> extensions =
      new java.util.LinkedHashMap<>();
}
