package io.ssp.api.v1alpha1;


import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.utils.Serialization;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** The samples and fixtures read into the Java types, with the fields the controllers use. */
class ApplicationApiSerializationTest {

  private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();

  private static <T> T read(String file, Class<T> type) throws IOException {
    return Serialization.unmarshal(Files.readString(ROOT.resolve(file)), type);
  }

  private static String doc(String file, int index) throws IOException {
    return Files.readString(ROOT.resolve(file)).split("(?m)^---\\s*$")[index];
  }

  @Test
  void application() throws IOException {
    Application app = read("config/samples/application-checkout.yaml", Application.class);
    assertThat(app.getSpec().owner.team).isEqualTo("payments");
    assertThat(app.getSpec().owner.groups).containsExactly("sg-payments-dev");
    assertThat(app.getSpec().type).isEqualTo("standard");
    assertThat(app.getSpec().clusterSets).containsExactly("team-payments", "shared-te");
  }

  @Test
  void applicationTypeDefaultsToStandard() {
    Application app =
        Serialization.unmarshal(
            "{\"kind\":\"Application\",\"spec\":{\"owner\":{\"team\":\"x\"}}}", Application.class);
    assertThat(app.getSpec().type).isEqualTo("standard");
    assertThat(app.getSpec().clusterSets).isEmpty();
  }

  @Test
  void environmentAndPromotionPath() throws IOException {
    Environment dv = read("config/samples/environment-dv.yaml", Environment.class);
    assertThat(dv.getSpec().stack).isEqualTo("np");
    assertThat(dv.getSpec().production).isFalse();
    assertThat(dv.getSpec().gateway.host).isEqualTo("dv.ssp.local");

    PromotionPath path = read("config/samples/promotionpath-dv-te.yaml", PromotionPath.class);
    assertThat(path.getSpec().source).isEqualTo("dv");
    assertThat(path.getSpec().targets).containsExactly("te");
  }

  @Test
  void componentTypeKeepsTemplatesAsJson() throws IOException {
    ClusterComponentType type =
        read("fixtures/platform/component-types/web-service.yaml", ClusterComponentType.class);
    assertThat(type.getSpec().workloadType).isEqualTo("deployment");
    assertThat(type.getSpec().resources)
        .extracting(r -> r.id)
        .containsExactly("deployment", "files", "service");
    assertThat(type.getSpec().resources.getFirst().template.at("/spec/replicas").asText())
        .isEqualTo("${environmentConfigs.replicas}");
    // Routes come from the endpoint types since plan week 17.
    ClusterEndpointType http =
        read("fixtures/platform/endpoint-types/http.yaml", ClusterEndpointType.class);
    assertThat(http.getSpec().visibilities)
        .containsOnlyKeys("project", "namespace", "internal", "external");
    assertThat(
            type.getSpec()
                .environmentConfigs
                .openAPIV3Schema
                .at("/properties/replicas/default")
                .asInt())
        .isEqualTo(1);
  }

  @Test
  void traitWithCreatesAndPatches() throws IOException {
    ClusterTrait trait = read("fixtures/platform/traits/autoscaler.yaml", ClusterTrait.class);
    assertThat(trait.getSpec().creates).hasSize(1);
    assertThat(trait.getSpec().patches.getFirst().target.kind).isEqualTo("Deployment");
    assertThat(trait.getSpec().patches.getFirst().operations.getFirst().op).isEqualTo("remove");
  }

  @Test
  void componentWorkloadAndBinding() throws IOException {
    Component c =
        Serialization.unmarshal(
            doc("config/samples/component-checkout-api.yaml", 0), Component.class);
    assertThat(c.getSpec().type).isEqualTo("web-service");
    assertThat(c.getSpec().traits.getFirst().instance()).isEqualTo("autoscaler");
    assertThat(c.getSpec().traits.getFirst().parameters.get("maxReplicas").asInt()).isEqualTo(6);
    assertThat(c.getSpec().autoRelease).isTrue();

    Workload w =
        Serialization.unmarshal(
            doc("config/samples/component-checkout-api.yaml", 1), Workload.class);
    assertThat(w.getSpec().endpoints.get("http").port).isEqualTo(8080);
    assertThat(w.getSpec().container.env.getFirst().name).isEqualTo("LOG_LEVEL");

    ReleaseBinding b =
        read("config/samples/releasebinding-checkout-api-dv.yaml", ReleaseBinding.class);
    assertThat(b.getSpec().environment).isEqualTo("dv");
    assertThat(b.getSpec().rollout.progressive.maxConcurrency).isEqualTo(1);
    assertThat(b.getSpec().state).isEqualTo("Active");
  }

  @Test
  void traitInstanceNameDefaultsToTheTraitAndIsNotSerialized() {
    TraitInstance t = new TraitInstance("autoscaler", null);
    assertThat(t.instance()).isEqualTo("autoscaler");
    assertThat(Serialization.asJson(t)).isEqualTo("{\"name\":\"autoscaler\"}");
  }
}
