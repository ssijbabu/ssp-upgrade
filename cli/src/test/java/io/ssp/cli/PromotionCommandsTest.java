package io.ssp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.util.List;
import org.junit.jupiter.api.Test;

class PromotionCommandsTest {

  @Test
  void pinWritesANewBindingOrChangesOnlyTheRelease() {
    String created = PromotionCommands.pin(null, "api", "te", "api-2");
    ReleaseBinding b = Serialization.unmarshal(created, ReleaseBinding.class);
    assertThat(b.getMetadata().getName()).isEqualTo("api-te");
    assertThat(b.getSpec().release).isEqualTo("api-2");
    assertThat(b.getSpec().component).isEqualTo("api");

    String existing =
        """
        apiVersion: ssp.io/v1alpha1
        kind: ReleaseBinding
        metadata: {name: api-te}
        spec:
          component: api
          environment: te
          release: api-1
          overrides:
            parameters: {replicas: 3}
        """;
    String promoted = PromotionCommands.pin(existing, "api", "te", "api-2");
    assertThat(promoted).isEqualTo(existing.replace("release: api-1", "release: api-2"));

    String noRelease = existing.replace("  release: api-1\n", "");
    assertThat(
            Serialization.unmarshal(
                    PromotionCommands.pin(noRelease, "api", "te", "api-2"), ReleaseBinding.class)
                .getSpec()
                .release)
        .isEqualTo("api-2");
  }

  @Test
  void historyListsEachEnvironmentsReleasesNewestFirst() {
    ReleaseBinding dv =
        Serialization.unmarshal(
            """
            {"apiVersion":"ssp.io/v1alpha1","kind":"ReleaseBinding","metadata":{"name":"api-dv"},"spec":{"component":"api","environment":"dv"},
             "status":{"release":"api-2","history":[{"release":"api-1","since":"2026-01-01T10:00:00Z"},{"release":"api-2","since":"2026-01-02T10:00:00Z"}]}}\
            """,
            ReleaseBinding.class);
    ReleaseBinding te =
        Serialization.unmarshal(
            """
            {"apiVersion":"ssp.io/v1alpha1","kind":"ReleaseBinding","metadata":{"name":"api-te"},"spec":{"component":"api","environment":"te","release":"api-1"},
             "status":{"release":"api-1","history":[{"release":"api-1","since":"2026-01-01T12:00:00Z"}]}}\
            """,
            ReleaseBinding.class);
    String out = PromotionCommands.history("api", List.of(dv, te), List.of());
    List<String> lines = out.lines().toList();
    assertThat(lines.get(1))
        .contains("2026-01-02T10:00:00Z", "dv", "api-2", "current (follows latest)");
    assertThat(lines.get(2)).contains("2026-01-01T12:00:00Z", "te", "api-1", "current");
    assertThat(lines.get(3)).contains("dv", "api-1");
  }
}
