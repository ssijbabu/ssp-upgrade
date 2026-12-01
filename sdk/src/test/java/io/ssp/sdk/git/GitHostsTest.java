package io.ssp.sdk.git;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.ssp.api.git.GitHost;
import io.ssp.api.git.GitHostSpec;
import io.ssp.api.git.PlatformRepositories;
import io.ssp.api.git.PlatformRepositoriesSpec;
import io.ssp.sdk.git.GitHosts.RepoRef;
import java.util.List;
import org.junit.jupiter.api.Test;

class GitHostsTest {

  static GitHost host(String name, String provider, String url, String... aliases) {
    GitHost h = new GitHost();
    h.setMetadata(new ObjectMetaBuilder().withName(name).build());
    GitHostSpec s = new GitHostSpec();
    s.provider = provider;
    s.url = url;
    s.aliases = List.of(aliases);
    h.setSpec(s);
    return h;
  }

  static PlatformRepositories platform() {
    PlatformRepositories p = new PlatformRepositories();
    p.setMetadata(new ObjectMetaBuilder().withName("default").build());
    PlatformRepositoriesSpec s = new PlatformRepositoriesSpec();
    s.fleet = repo("ado", "ssp/fleet");
    s.platform = repo("ado", "ssp/platform");
    p.setSpec(s);
    return p;
  }

  static PlatformRepositoriesSpec.Repository repo(String host, String name) {
    var r = new PlatformRepositoriesSpec.Repository();
    r.host = host;
    r.name = name;
    return r;
  }

  final GitHosts hosts =
      new GitHosts(
          List.of(
              host("github", "github", "https://github.com/contoso"),
              host("github-ghes", "github", "https://ghes.contoso.internal/contoso"),
              host("gitlab", "gitlab", "https://gitlab.contoso.internal"),
              host("gitlab-payments", "gitlab", "https://gitlab.contoso.internal/payments"),
              host(
                  "ado",
                  "azure-devops",
                  "https://dev.azure.com/contoso",
                  "https://contoso.visualstudio.com"),
              host(
                  "gitea",
                  "gitea",
                  "http://hub-control-plane:30300/ssp",
                  "http://gitea-http.gitea.svc.cluster.local:3000/ssp")),
          platform());

  @Test
  void applicationRepositoriesGoToTheirHostByUrl() {
    assertThat(hosts.forUrl("https://github.com/contoso/checkout.git", "main", null))
        .contains(new RepoRef("github", "checkout", "main"));
    assertThat(hosts.forUrl("https://ghes.contoso.internal/contoso/ledger", null, null))
        .contains(new RepoRef("github-ghes", "ledger", "main"));
    // Azure DevOps: project and repository; the alias is the same organisation.
    assertThat(hosts.forUrl("https://contoso.visualstudio.com/payments/_git/search", "dev", null))
        .contains(new RepoRef("ado", "payments/_git/search", "dev"));
    // The in-cluster alias of the local Gitea.
    assertThat(
            hosts.forUrl(
                "http://gitea-http.gitea.svc.cluster.local:3000/ssp/checkout.git", null, null))
        .contains(new RepoRef("gitea", "checkout", "main"));
  }

  @Test
  void theLongestPrefixWinsAndANamedHostDecides() {
    assertThat(hosts.forUrl("https://gitlab.contoso.internal/payments/api.git", null, null))
        .contains(new RepoRef("gitlab-payments", "api", "main"));
    assertThat(hosts.forUrl("https://gitlab.contoso.internal/search/api.git", null, null))
        .contains(new RepoRef("gitlab", "search/api", "main"));
    assertThat(hosts.forUrl("https://gitlab.contoso.internal/payments/api.git", null, "gitlab"))
        .contains(new RepoRef("gitlab", "payments/api", "main"));
  }

  @Test
  void urlsAreComparedWithoutCredentialsCaseOrSuffix() {
    assertThat(hosts.forUrl("https://token@GitHub.com/contoso/checkout/", null, null))
        .contains(new RepoRef("github", "checkout", "main"));
    // Another organisation on the same host is not this host.
    assertThat(hosts.forUrl("https://github.com/someone-else/checkout", null, null)).isEmpty();
    assertThat(hosts.forUrl("https://github.com/contoso", null, null)).isEmpty();
    assertThat(hosts.forUrl("https://bitbucket.org/contoso/x", null, null)).isEmpty();
  }

  @Test
  void rolesAndTeams() {
    assertThat(hosts.role("fleet")).contains(new RepoRef("ado", "ssp/fleet", "main"));
    assertThat(hosts.role("releases")).isEmpty();
    GitHost h = host("github", "github", "https://github.com/contoso");
    assertThat(GitHosts.allows(h, "payments")).isTrue();
    h.getSpec().applications.teams = List.of("search");
    assertThat(GitHosts.allows(h, "payments")).isFalse();
    assertThat(GitHosts.allows(h, "search")).isTrue();
  }

  @Test
  void links() {
    assertThat(
            GitHosts.link(
                "http://localhost:3000/ssp/{repo}/src/branch/{ref}/{path}",
                "fleet",
                "main",
                "/np/clusters/a.yaml",
                null))
        .isEqualTo("http://localhost:3000/ssp/fleet/src/branch/main/np/clusters/a.yaml");
  }
}
