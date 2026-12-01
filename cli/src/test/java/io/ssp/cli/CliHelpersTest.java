package io.ssp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import java.util.List;
import org.junit.jupiter.api.Test;

class CliHelpersTest {

  private static ClusterType type() {
    return Serialization.unmarshal(
        """
        apiVersion: ssp.io/v1alpha1
        kind: ClusterType
        metadata: {name: local-small}
        spec:
          provider: local
          clusterClass: {name: ssp-docker, namespace: ssp-cluster-classes}
          kubernetesVersions: [v1.36.1, v1.36.10, v1.35.5]
          sizes: {small: {controlPlane: 1, workers: 1}}
          environments: [dv, te]
        """,
        ClusterType.class);
  }

  @Test
  void requestFileIsAValidKubernetesCluster() {
    String yaml =
        ClusterRequestFile.render(
            "payments-dv", "local-small", "payments", "dv", "np", "small", "v1.36.1");
    KubernetesCluster kc = Serialization.unmarshal(yaml, KubernetesCluster.class);
    assertThat(kc.getMetadata().getName()).isEqualTo("payments-dv");
    assertThat(kc.getSpec().getVersion()).isEqualTo("v1.36.1");
  }

  @Test
  void newestVersionComparesNumerically() {
    assertThat(ClusterRequestFile.newestVersion(type())).isEqualTo("v1.36.10");
  }

  @Test
  void checksMatchTheType() {
    assertThat(ClusterRequestFile.checkAgainstType(type(), "dv", "np", "small", "v1.36.1"))
        .isEmpty();
    assertThat(ClusterRequestFile.checkAgainstType(type(), "pr", "pr", "large", "v1.20.0"))
        .hasSize(4);
  }

  @Test
  void parsesRemotes() {
    assertThat(GitRepo.RemoteRef.parse("http://localhost:3000/ssp/fleet.git"))
        .get()
        .satisfies(r -> {
          assertThat(r.webBase()).isEqualTo("http://localhost:3000");
          assertThat(r.owner()).isEqualTo("ssp");
          assertThat(r.repo()).isEqualTo("fleet");
        });
    assertThat(GitRepo.RemoteRef.parse("git@github.com:acme/fleet.git"))
        .get()
        .satisfies(r -> assertThat(r.host()).isEqualTo("github.com"));
    assertThat(GitRepo.RemoteRef.parse("https://user@github.com/acme/fleet"))
        .get()
        .satisfies(r -> assertThat(r.repo()).isEqualTo("fleet"));
  }

  static io.ssp.api.git.GitHost host(String provider, String url, String web) {
    var h = new io.ssp.api.git.GitHost();
    h.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder().withName(provider).build());
    var s = new io.ssp.api.git.GitHostSpec();
    s.provider = provider;
    s.url = url;
    s.webUrl = web;
    h.setSpec(s);
    return h;
  }

  @Test
  void thePullRequestToolFollowsTheRemotesGitHost() {
    var hosts =
        List.of(
            host("gitea", "http://hub-control-plane:30300/ssp", "http://localhost:3000/ssp"),
            host("gitlab", "https://gitlab.contoso.internal", null),
            host("azure-devops", "https://dev.azure.com/contoso", null));
    // A checkout of the local Gitea, cloned from its web address.
    assertThat(GitRepo.provider("http://localhost:3000/ssp/fleet.git", hosts)).isEqualTo("gitea");
    assertThat(GitRepo.provider("https://token@gitlab.contoso.internal/payments/api", hosts))
        .isEqualTo("gitlab");
    assertThat(GitRepo.provider("https://dev.azure.com/contoso/ssp/_git/fleet", hosts))
        .isEqualTo("azure-devops");
    assertThat(GitRepo.provider("https://github.com/acme/x.git", hosts)).isNull();
  }

  @Test
  void tableAlignsColumns() {
    String out =
        Table.render(
            List.of("NAME", "PHASE"), List.of(List.of("payments-dv", "Ready"), List.of("x", "")));
    assertThat(out)
        .isEqualTo(
            """
            NAME          PHASE
            payments-dv   Ready
            x
            """);
  }

  @Test
  void recognisesHubContexts() {
    assertThat(ContextCommand.hubHint("kind-hub")).isEqualTo("local");
    assertThat(ContextCommand.hubHint("aks-np-hub")).isEqualTo("np");
    assertThat(ContextCommand.hubHint("dev")).isEmpty();
  }

  @Test
  void changeKeepsEverythingButSizeAndVersion() {
    String original =
        ClusterRequestFile.render(
            "payments-dv", "local-small", "payments", "dv", "np", "small", "v1.36.1");
    String scaled = ClusterRequestFile.change(original, "medium", null);
    KubernetesCluster kc = Serialization.unmarshal(scaled, KubernetesCluster.class);
    assertThat(kc.getSpec().getSize()).isEqualTo("medium");
    assertThat(kc.getSpec().getVersion()).isEqualTo("v1.36.1");
    assertThat(kc.getSpec().getTeam()).isEqualTo("payments");

    KubernetesCluster upgraded =
        Serialization.unmarshal(
            ClusterRequestFile.change(scaled, null, "v1.36.4"), KubernetesCluster.class);
    assertThat(upgraded.getSpec().getSize()).isEqualTo("medium");
    assertThat(upgraded.getSpec().getVersion()).isEqualTo("v1.36.4");
  }
}
