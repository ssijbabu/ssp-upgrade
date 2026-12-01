package io.ssp.core.admission;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.ssp.api.git.GitHost;
import io.ssp.api.git.GitHostSpec;
import io.ssp.api.v1alpha1.Application;
import io.ssp.api.v1alpha1.ApplicationSpec;
import java.util.List;
import org.junit.jupiter.api.Test;

class ApplicationAdmissionTest {

  static GitHost host(String name, String url, String... teams) {
    GitHost h = new GitHost();
    h.setMetadata(new ObjectMetaBuilder().withName(name).build());
    GitHostSpec s = new GitHostSpec();
    s.provider = "github";
    s.url = url;
    if (teams.length > 0) {
      s.applications.teams = List.of(teams);
    }
    h.setSpec(s);
    return h;
  }

  static Application app(String team, String url, String host) {
    Application a = new Application();
    a.setMetadata(new ObjectMetaBuilder().withName("checkout").build());
    ApplicationSpec s = new ApplicationSpec();
    s.owner = new ApplicationSpec.Owner();
    s.owner.team = team;
    if (url != null) {
      s.repository = new ApplicationSpec.Repository();
      s.repository.url = url;
      s.repository.host = host;
    }
    a.setSpec(s);
    return a;
  }

  final List<GitHost> hosts =
      List.of(
          host("github", "https://github.com/contoso"),
          host("gitlab", "https://gitlab.contoso.internal", "search"));

  @Test
  void aRepositoryOnAKnownHostOpenToTheTeamIsAccepted() {
    assertThat(
            ApplicationAdmission.problems(
                app("payments", "https://github.com/contoso/checkout.git", null), hosts))
        .isEmpty();
    assertThat(
            ApplicationAdmission.problems(
                app("search", "https://gitlab.contoso.internal/search/api.git", null), hosts))
        .isEmpty();
    // No repository (production applications), or no hosts at all (before ADR-015).
    assertThat(ApplicationAdmission.problems(app("payments", null, null), hosts)).isEmpty();
    assertThat(
            ApplicationAdmission.problems(
                app("payments", "https://elsewhere/x.git", null), List.of()))
        .isEmpty();
  }

  @Test
  void otherRepositoriesAreRefused() {
    assertThat(
            ApplicationAdmission.problems(
                app("payments", "https://bitbucket.org/contoso/checkout.git", null), hosts))
        .singleElement()
        .asString()
        .contains("is on none of this stack's Git hosts");
    assertThat(
            ApplicationAdmission.problems(
                app("payments", "https://gitlab.contoso.internal/payments/api.git", null), hosts))
        .singleElement()
        .asString()
        .contains("team payments may not keep applications on Git host gitlab");
    assertThat(
            ApplicationAdmission.problems(
                app("payments", "https://github.com/contoso/checkout.git", "gitea"), hosts))
        .singleElement()
        .asString()
        .contains("no GitHost gitea");
  }
}
