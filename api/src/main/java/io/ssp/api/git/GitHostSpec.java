package io.ssp.api.git;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import java.util.ArrayList;
import java.util.List;

/** A Git host: provider, address, credentials, and who may use it for applications. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class GitHostSpec {

  public static final String GITEA = "gitea";
  public static final String GITHUB = "github";
  public static final String GITLAB = "gitlab";
  public static final String AZURE_DEVOPS = "azure-devops";

  @Required
  @Pattern("^(gitea|github|gitlab|azure-devops)$")
  @JsonPropertyDescription(
      "The provider module that serves this host: gitea, github, gitlab or azure-devops.")
  public String provider;

  @Required
  @Pattern("^https?://.+[^/]$")
  @JsonPropertyDescription(
      "Where SSP and Flux reach the host, down to the organisation (Gitea, GitHub), group (GitLab)"
          + " or organisation (Azure DevOps), for example https://github.com/contoso. Repositories"
          + " under this URL belong to this host; their names are the rest of the path.")
  public String url;

  @Size(max = 8)
  @JsonPropertyDescription(
      "Other URLs of the same host and organisation (an old domain, an in-cluster address). A"
          + " repository URL under one of them belongs to this host too.")
  public List<String> aliases = new ArrayList<>();

  @JsonPropertyDescription("The same place as browsers reach it, for links. Default: url.")
  public String webUrl;

  @JsonPropertyDescription("How SSP and Flux authenticate. Empty: anonymous reads only.")
  public Auth auth = new Auth();

  @Default("email")
  @Pattern("^(entra|email|none)$")
  @JsonPropertyDescription(
      "How host users map to SSP users: entra (the host federates with Entra), email, or none.")
  public String identity = "email";

  @JsonPropertyDescription("Which teams may keep application repositories on this host.")
  public Applications applications = new Applications();

  @Default("false")
  @JsonPropertyDescription(
      "true: the provider also applies the host's settings (branch rules, checks); false: it only"
          + " checks them and reports what is missing.")
  public boolean manageSettings;

  /** Credentials; at most one kind. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Auth {
    @JsonPropertyDescription(
        "A Secret in ssp-system with a token (key token) the provider uses, and, for Flux,"
            + " username and password.")
    public SecretRef secretRef;

    @JsonPropertyDescription("Azure workload identity (Azure DevOps), by client ID.")
    public WorkloadIdentity workloadIdentity;

    @JsonPropertyDescription(
        "A GitHub App: its IDs, and a Secret in ssp-system with the private key"
            + " (key githubAppPrivateKey).")
    public GithubApp githubApp;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class SecretRef {
    @Required public String name;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class WorkloadIdentity {
    @Required public String clientId;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class GithubApp {
    @Required public Long appId;
    @Required public Long installationId;
    @Required public SecretRef secretRef;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Applications {
    @Size(max = 256)
    @JsonPropertyDescription("Team names, or \"*\" for any team (the default).")
    public List<String> teams = new ArrayList<>(List.of("*"));
  }
}
