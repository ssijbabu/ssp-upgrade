package io.ssp.controllers.admission;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.PromotionPath;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.util.List;
import org.junit.jupiter.api.Test;

class PromotionRulesTest {

  static final List<PromotionPath> PATHS =
      List.of(
          Serialization.unmarshal(
              "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"PromotionPath\",\"metadata\":{\"name\":\"dv-to-te\"},\"spec\":{\"source\":\"dv\",\"targets\":[\"te\"]}}",
              PromotionPath.class));

  static ReleaseBinding binding(
      String name, String env, String release, String statusRelease, String ready) {
    String spec =
        "{\"environment\":\""
            + env
            + "\""
            + (release == null ? ",\"component\":\"api\"" : ",\"release\":\"" + release + "\"")
            + "}";
    String status =
        statusRelease == null
            ? ""
            : ",\"status\":{\"release\":\""
                + statusRelease
                + "\",\"conditions\":[{\"type\":\"Ready\",\"status\":\""
                + ready
                + "\",\"message\":\"payments-dv Degraded: crash\"}]}";
    return Serialization.unmarshal(
        "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"ReleaseBinding\",\"metadata\":{\"name\":\""
            + name
            + "\"},\"spec\":"
            + spec
            + status
            + "}",
        ReleaseBinding.class);
  }

  @Test
  void dvTakesAnyRelease() {
    assertThat(PromotionRules.validate(binding("api-dv", "dv", null, null, null), PATHS, List.of()))
        .isEmpty();
  }

  @Test
  void teNeedsAPinnedReleaseThatRunsReadyInDv() {
    assertThat(PromotionRules.validate(binding("api-te", "te", null, null, null), PATHS, List.of()))
        .containsExactly(
            "te is promoted to from dv: a te binding must pin a release (spec.release)");
    assertThat(
            PromotionRules.validate(
                binding("api-te", "te", "api-2", null, null),
                PATHS,
                List.of(binding("api-dv", "dv", null, "api-1", "True"))))
        .containsExactly("release api-2 cannot be promoted to te: no dv binding runs it");
    assertThat(
            PromotionRules.validate(
                binding("api-te", "te", "api-2", null, null),
                PATHS,
                List.of(binding("api-dv", "dv", null, "api-2", "False"))))
        .containsExactly(
            "release api-2 cannot be promoted to te: it is not healthy in dv (api-dv: payments-dv Degraded: crash)");
    assertThat(
            PromotionRules.validate(
                binding("api-te", "te", "api-2", null, null),
                PATHS,
                List.of(binding("api-dv", "dv", null, "api-2", "True"))))
        .isEmpty();
  }

  @Test
  void aRollbackToAReleaseTheBindingRanBeforeIsAllowed() {
    ReleaseBinding stored =
        Serialization.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"ReleaseBinding\",\"metadata\":{\"name\":\"api-te\"},"
                + "\"spec\":{\"environment\":\"te\",\"release\":\"api-2\"},"
                + "\"status\":{\"release\":\"api-2\",\"history\":[{\"release\":\"api-1\",\"since\":\"t1\"},{\"release\":\"api-2\",\"since\":\"t2\"}]}}",
            ReleaseBinding.class);
    List<ReleaseBinding> dvRuns3 = List.of(binding("api-dv", "dv", null, "api-3", "True"));
    // Back to api-1, which te ran before: allowed although dv runs api-3.
    assertThat(
            PromotionRules.validate(
                binding("api-te", "te", "api-1", null, null), PATHS, dvRuns3, stored))
        .isEmpty();
    // Also when only the stored binding among the siblings has the history.
    assertThat(
            PromotionRules.validate(
                binding("api-te", "te", "api-1", null, null),
                PATHS,
                List.of(dvRuns3.get(0), stored)))
        .isEmpty();
    // A release te never ran still has to come from dv.
    assertThat(
            PromotionRules.validate(
                binding("api-te", "te", "api-0", null, null), PATHS, dvRuns3, stored))
        .containsExactly("release api-0 cannot be promoted to te: no dv binding runs it");
  }

  @Test
  void onlyAChangedReleaseIsCheckedAgain() {
    ReleaseBinding old = binding("api-te", "te", "api-1", null, null);
    assertThat(PromotionRules.releaseChanged(old, binding("api-te", "te", "api-1", null, null)))
        .isFalse();
    assertThat(PromotionRules.releaseChanged(old, binding("api-te", "te", "api-2", null, null)))
        .isTrue();
    assertThat(PromotionRules.releaseChanged(null, old)).isTrue();
  }
}
