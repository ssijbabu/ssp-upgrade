package io.ssp.modules.clusters;

import io.ssp.sdk.SemVer;

import static org.assertj.core.api.Assertions.assertThat;

import io.ssp.core.Fixtures;
import org.junit.jupiter.api.Test;

class ClusterRequestRulesTest {

  @Test
  void validRequestHasNoProblems() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    assertThat(ClusterRequestRules.validate(kc, Fixtures.localSmall(), null)).isEmpty();
  }

  @Test
  void suffixedNamesAreAllowed() {
    var kc = Fixtures.cluster("payments-dv-2", "payments", "dv", "v1.36.1");
    assertThat(ClusterRequestRules.validate(kc, Fixtures.localSmall(), null)).isEmpty();
  }

  @Test
  void missingTypeIsReported() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    assertThat(ClusterRequestRules.validate(kc, null, null))
        .containsExactly("cluster type \"local-small\" does not exist");
  }

  @Test
  void environmentVersionSizeAndNameAreChecked() {
    var kc = Fixtures.cluster("orders-dv", "payments", "pr", "v1.30.0");
    kc.getSpec().setSize("huge");
    assertThat(ClusterRequestRules.validate(kc, Fixtures.localSmall(), null))
        .anyMatch(p -> p.contains("does not allow environment \"pr\""))
        .anyMatch(p -> p.contains("has no size \"huge\""))
        .anyMatch(p -> p.contains("does not allow version v1.30.0"))
        .anyMatch(p -> p.contains("name must be \"payments-pr\""));
  }

  @Test
  void productionStackNeedsATypeThatAllowsIt() {
    var kc = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    kc.getSpec().setStack("pr");
    assertThat(ClusterRequestRules.validate(kc, Fixtures.localSmall(), null))
        .containsExactly("type \"local-small\" does not allow stack \"pr\" (allowed: np)");
  }

  @Test
  void platformClustersStartWithTheStack() {
    var ok = Fixtures.cluster("np-build", "platform", "dv", "v1.36.1");
    var bad = Fixtures.cluster("build", "platform", "dv", "v1.36.1");
    assertThat(ClusterRequestRules.validate(ok, Fixtures.localSmall(), null)).isEmpty();
    assertThat(ClusterRequestRules.validate(bad, Fixtures.localSmall(), null))
        .anyMatch(p -> p.contains("must start with \"np-\""));
  }

  @Test
  void updatesCannotChangeIdentityOrDowngrade() {
    var old = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.4");
    var changed = Fixtures.cluster("payments-dv", "orders", "dv", "v1.36.1");
    assertThat(ClusterRequestRules.validate(changed, Fixtures.localSmall(), old))
        .anyMatch(p -> p.startsWith("team cannot change"))
        .anyMatch(p -> p.startsWith("version cannot go down"));
  }

  @Test
  void upgradeToAnAllowedVersionIsFine() {
    var old = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.1");
    var upgraded = Fixtures.cluster("payments-dv", "payments", "dv", "v1.36.4");
    assertThat(ClusterRequestRules.validate(upgraded, Fixtures.localSmall(), old)).isEmpty();
  }

  @Test
  void keepingARetiredVersionIsAllowed() {
    var old = Fixtures.cluster("payments-dv", "payments", "dv", "v1.35.0");
    var resized = Fixtures.cluster("payments-dv", "payments", "dv", "v1.35.0");
    resized.getSpec().setSize("medium");
    assertThat(ClusterRequestRules.validate(resized, Fixtures.localSmall(), old)).isEmpty();
  }

  @Test
  void semverComparesNumerically() {
    assertThat(SemVer.compare("v1.36.10", "v1.36.9")).isPositive();
    assertThat(SemVer.compare("v1.36.1", "v1.36.1")).isZero();
    assertThat(SemVer.compare("1.35.9", "v1.36.0")).isNegative();
  }

  @org.junit.jupiter.api.Test
  void onlyPlatformClustersMayBeBuildClusters() {
    var team = new io.ssp.modules.clusters.api.KubernetesClusterSpec();
    team.setTeam("payments");
    team.setPlane("build");
    org.assertj.core.api.Assertions.assertThat(ClusterRequestRules.planeProblems(team))
        .containsExactly("plane build is for platform clusters (team: platform)");
    team.setTeam("platform");
    org.assertj.core.api.Assertions.assertThat(ClusterRequestRules.planeProblems(team)).isEmpty();
    org.assertj.core.api.Assertions.assertThat(
            new io.ssp.modules.clusters.api.KubernetesClusterSpec().getPlane())
        .isEqualTo("application");
  }
}
