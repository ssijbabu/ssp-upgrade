package io.ssp.api.git;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import java.util.ArrayList;
import java.util.List;

/** The roles, the approval rules and production integrity. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PlatformRepositoriesSpec {

  public static final String FLEET = "fleet";
  public static final String PLATFORM = "platform";
  public static final String RELEASES = "releases";

  @Required
  @JsonPropertyDescription(
      "The fleet repository: one folder per stack (np/, pr/) with clusters, environments,"
          + " promotion paths and applications.")
  public Repository fleet;

  @Required
  @JsonPropertyDescription("The platform repository: platform kinds, add-ons and modules.")
  public Repository platform;

  @JsonPropertyDescription(
      "The releases repository (releases-pr): production's only entry. Absent: no production"
          + " stack.")
  public Repository releases;

  @Size(max = 32)
  @JsonPropertyDescription(
      "Who must approve a change, per repository and folder. A pull request touching a folder"
          + " needs an approval from one of its groups.")
  public List<Approval> approvals = new ArrayList<>();

  @Default("signedCommits")
  @Pattern("^(signedCommits|signedArtifact)$")
  @JsonPropertyDescription(
      "How the pr hub checks what it applies from fleet/pr/ and releases: signedCommits (commits"
          + " signed by the host) or signedArtifact (an OCI artifact signed by a pipeline).")
  public String productionIntegrity = "signedCommits";

  /** The repository of a role, or null. */
  @JsonIgnore
  public Repository role(String role) {
    return switch (role) {
      case FLEET -> fleet;
      case PLATFORM -> platform;
      case RELEASES -> releases;
      default -> null;
    };
  }

  /** A repository on a {@link GitHost}. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Repository {
    @Required
    @JsonPropertyDescription("The GitHost it lives on.")
    public String host;

    @Required
    @JsonPropertyDescription(
        "Its name under the host's url, for example fleet, or ssp/fleet (Azure DevOps project and"
            + " repository).")
    public String name;

    @Default("main")
    public String branch = "main";
  }

  /** One rule: a change under {@code path} of {@code repository} needs one of {@code groups}. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Approval {
    @Required
    @Pattern("^(fleet|platform|releases)$")
    public String repository;

    @Required
    @Pattern("^/([^/]+/)*$")
    @JsonPropertyDescription("A folder, starting and ending with /: / is the whole repository.")
    public String path;

    @Required
    @Size(min = 1, max = 8)
    @JsonPropertyDescription("Groups on the host (teams) whose members may approve.")
    public List<String> groups = new ArrayList<>();
  }
}
