package io.ssp.controllers.release;

import static org.assertj.core.api.Assertions.assertThat;

import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.template.Budget;
import io.ssp.template.ComponentRenderer;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReleasesTest {

  private static ComponentRelease build(String image, ClusterComponentType type) {
    return Releases.build(
        ReleaseTestData.component(),
        ReleaseTestData.workload(image),
        type,
        Map.of("autoscaler", ReleaseTestData.autoscaler()));
  }

  @Test
  void theSameInputsGiveTheSameReleaseAndAChangeGivesANewOne() {
    var a = build("nginx:1", ReleaseTestData.webService());
    var b = build("nginx:1", ReleaseTestData.webService());
    var c = build("nginx:2", ReleaseTestData.webService());
    assertThat(a.getMetadata().getName())
        .isEqualTo(b.getMetadata().getName())
        .matches("checkout-api-[0-9a-f]{10}");
    assertThat(c.getMetadata().getName()).isNotEqualTo(a.getMetadata().getName());
  }

  @Test
  void recordsTheTypeAndTraitVersionsAndTheOwner() {
    var r = build("nginx:1", ReleaseTestData.webService());
    assertThat(r.getMetadata().getLabels())
        .containsEntry("ssp.io/component", "checkout-api")
        .containsEntry("ssp.io/component-type", "web-service")
        .containsEntry("ssp.io/component-type-generation", "1");
    assertThat(r.getMetadata().getAnnotations())
        .containsEntry("ssp.io/trait-generations", "autoscaler=1");
    assertThat(r.getMetadata().getOwnerReferences().getFirst().getName()).isEqualTo("checkout-api");
    assertThat(r.getSpec().traits).extracting(t -> t.name).containsExactly("autoscaler");
  }

  @Test
  void anOldReleaseRendersTheSameAfterTheTypeChanges() {
    var release = build("nginx:1", ReleaseTestData.webService());
    var before =
        new ComponentRenderer()
            .render(Releases.renderInput(release, "checkout", "dv", null, null), Budget.defaults());

    ClusterComponentType changed = ReleaseTestData.webService();
    changed.getSpec().resources.getFirst().template =
        io.fabric8.kubernetes.client.utils.Serialization.jsonMapper()
            .createObjectNode()
            .put("apiVersion", "apps/v1")
            .put("kind", "Deployment")
            .set(
                "metadata",
                io.fabric8.kubernetes.client.utils.Serialization.jsonMapper()
                    .createObjectNode()
                    .put("name", "changed"));
    changed.getMetadata().setGeneration(2L);
    // The live type changed; the release keeps its own copy.
    var after =
        new ComponentRenderer()
            .render(Releases.renderInput(release, "checkout", "dv", null, null), Budget.defaults());
    assertThat(after.toString()).isEqualTo(before.toString());
    assertThat(build("nginx:1", changed).getMetadata().getName())
        .as("a new release would use the new type")
        .isNotEqualTo(release.getMetadata().getName());
  }
}
