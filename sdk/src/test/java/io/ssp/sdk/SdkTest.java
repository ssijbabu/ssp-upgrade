package io.ssp.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class SdkTest {

  @Test
  void apiServerAndCoreCallsNeedNoUser() {
    // The API server calls the conversion webhook without a user; a 401 there breaks every apply.
    assertThat(ModuleApiFilter.exempt("/convert")).isTrue();
    assertThat(ModuleApiFilter.exempt("convert")).isTrue();
    assertThat(ModuleApiFilter.exempt("/admission/validate")).isTrue();
    assertThat(ModuleApiFilter.exempt("/render/v1")).isTrue();
    assertThat(ModuleApiFilter.exempt("/q/health")).isTrue();
    assertThat(ModuleApiFilter.exempt("/clusters/v1/info")).isTrue();
    assertThat(ModuleApiFilter.exempt("/clusters/v1/render")).isTrue();
    // The Git host contract (ADR-015) on Git provider modules.
    assertThat(ModuleApiFilter.exempt("/git/v1/pull-request")).isTrue();
    assertThat(ModuleApiFilter.exempt("/gitops/v1/x")).isFalse();
    // The clusters module's user API shares the prefix: it needs a user.
    assertThat(ModuleApiFilter.exempt("/clusters/v1/clusters")).isFalse();
    assertThat(ModuleApiFilter.exempt("/clusters/v1/cluster-types")).isFalse();
    assertThat(ModuleApiFilter.exempt("/clusters/v1/addons")).isFalse();
    assertThat(ModuleApiFilter.exempt("/alerts/v1/environments/dv")).isFalse();
    assertThat(ModuleApiFilter.exempt("/converter")).isFalse();
    // A module's own declared paths (alerts: Alertmanager's webhook), exact matches only.
    var alerts = List.of("/incidents/v1/alertmanager");
    assertThat(ModuleApiFilter.declared("incidents/v1/alertmanager", alerts)).isTrue();
    assertThat(ModuleApiFilter.declared("/incidents/v1/alertmanager/x", alerts)).isFalse();
    assertThat(ModuleApiFilter.declared("/alerts/v1/incidents", alerts)).isFalse();
  }

  @Test
  void semverRanges() {
    assertThat(SemverRange.satisfies("1.4.0", ">=1.2.0 <2.0.0")).isTrue();
    assertThat(SemverRange.satisfies("2.0.0", ">=1.2.0 <2.0.0")).isFalse();
    assertThat(SemverRange.satisfies("1.9.3", "^1.2.0")).isTrue();
    assertThat(SemverRange.satisfies("0.3.0", "^0.2.0")).isFalse();
    assertThat(SemverRange.satisfies("1.2.9", "~1.2.0")).isTrue();
    assertThat(SemverRange.satisfies("1.3.0", "~1.2.0")).isFalse();
    assertThat(SemverRange.satisfies("3.1.0", "1.x || 3.x")).isTrue();
    assertThat(SemverRange.satisfies("1.0.0-rc.1", ">=1.0.0"))
        .as("pre-release before release")
        .isFalse();
    assertThat(SemverRange.satisfies("1.0.0", "")).isTrue();
  }

  @Test
  void signedUsersVerifyOnlyWithTheKeyAndBeforeTheyExpire() {
    byte[] key = "k".repeat(48).getBytes(StandardCharsets.UTF_8);
    String token = SignedUser.sign(key, "jane", List.of("sg-dev"), 1060);
    Caller c = SignedUser.verify(token, key, 1000);
    assertThat(c.user()).isEqualTo("jane");
    assertThat(c.groups()).containsExactly("sg-dev");
    assertThat(SignedUser.verify(token, key, 2000)).as("expired").isNull();
    assertThat(SignedUser.verify(token, "x".repeat(48).getBytes(StandardCharsets.UTF_8), 1000))
        .as("other key")
        .isNull();
    String[] p = token.split("\\.");
    assertThat(SignedUser.verify(p[0] + "." + p[1] + "x." + p[2], key, 1000))
        .as("tampered")
        .isNull();
  }

  @Test
  void conditionsCarryTheModulesGroup() {
    var c = Conditions.of("networking.ssp.io", "Connected", true, "Resolved", null);
    assertThat(c.type).isEqualTo("networking.ssp.io/Connected");
    assertThat(c.status).isEqualTo("True");
    assertThat(Conditions.owned("networking.ssp.io", c.type)).isTrue();
    assertThat(Conditions.owned("build.ssp.io", c.type)).isFalse();
  }
}
