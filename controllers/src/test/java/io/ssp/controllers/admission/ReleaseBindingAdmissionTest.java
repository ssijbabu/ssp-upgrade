package io.ssp.controllers.admission;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.admission.v1.AdmissionRequest;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionRequestBuilder;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ClusterTrait;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.api.v1alpha1.TraitInstance;
import io.ssp.api.v1alpha1.Workload;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReleaseBindingAdmissionTest {

  static ComponentRelease release() throws Exception {
    ClusterComponentType type =
        Serialization.unmarshal(
            Files.readString(Path.of("../fixtures/platform/component-types/web-service.yaml")),
            ClusterComponentType.class);
    ClusterTrait autoscaler =
        Serialization.unmarshal(
            Files.readString(Path.of("../fixtures/platform/traits/autoscaler.yaml")),
            ClusterTrait.class);
    Component c =
        Serialization.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"Component\",\"metadata\":{\"name\":\"api\",\"namespace\":\"app-shop\"},\"spec\":{\"type\":\"web-service\"}}",
            Component.class);
    c.getSpec().traits = List.of(new TraitInstance("autoscaler", null));
    Workload w =
        Serialization.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"Workload\",\"metadata\":{\"name\":\"api\"},\"spec\":{\"component\":\"api\",\"container\":{\"image\":\"x\"}}}",
            Workload.class);
    return io.ssp.controllers.release.Releases.build(c, w, type, Map.of("autoscaler", autoscaler));
  }

  static ReleaseBindingSpec.Overrides overrides(String json) {
    return Serialization.unmarshal(json, ReleaseBindingSpec.Overrides.class);
  }

  @Test
  void acceptsOverridesThatFitTheRelease() throws Exception {
    assertThat(
            OverrideRules.validate(
                release(),
                overrides(
                    "{\"parameters\":{\"replicas\":2,\"resources\":{\"cpu\":\"250m\"}},\"traits\":{\"autoscaler\":{\"maxReplicas\":4}},"
                        + "\"files\":[{\"name\":\"a.conf\",\"mountPath\":\"/etc/a.conf\",\"value\":\"x\"}]}")))
        .isEmpty();
    assertThat(OverrideRules.validate(release(), null)).isEmpty();
  }

  @Test
  void refusesEveryOverrideThatDoesNotFit() throws Exception {
    assertThat(
            OverrideRules.validate(
                release(),
                overrides(
                    "{\"parameters\":{\"replicas\":-1,\"colour\":\"red\"},\"traits\":{\"autoscaler\":{\"enabled\":\"yes\"},\"cache\":{}},"
                        + "\"files\":[{\"name\":\"a b\",\"mountPath\":\"etc\"},{\"name\":\"ok\",\"mountPath\":\"/x\"},{\"name\":\"ok\",\"mountPath\":\"/y\"}]}")))
        .containsExactly(
            "overrides.parameters.replicas: must be at least 0",
            "overrides.parameters.colour: unknown field",
            "overrides.traits.autoscaler.enabled: must be a boolean, got \"yes\"",
            "overrides.traits.cache: the release has no trait instance cache (it has: autoscaler)",
            "overrides.files: \"a b\" is not a valid file name (letters, digits, '-', '_', '.')",
            "overrides.files.a b: mountPath must be an absolute path",
            "overrides.files: ok is listed twice");
  }

  @Test
  void theWebhookRefusesWithTheMessagesAndLetsUnknownReleasesThrough() throws Exception {
    ComponentRelease r = release();
    KubernetesSerialization s = new KubernetesSerialization();
    ReleaseBindingAdmission admission =
        new ReleaseBindingAdmission(
            s,
            (ns, name) -> name.equals(r.getMetadata().getName()) ? r : null,
            (ns, name) -> null,
            List::of,
            ns -> List.of());
    AdmissionRequest bad =
        request(
            s,
            "{\"release\":\""
                + r.getMetadata().getName()
                + "\",\"environment\":\"dv\",\"overrides\":{\"parameters\":{\"replicas\":\"two\"}}}");
    var refused = admission.decide(bad);
    assertThat(refused.getAllowed()).isFalse();
    assertThat(refused.getStatus().getMessage())
        .isEqualTo("overrides.parameters.replicas: must be an integer, got \"two\"");
    assertThat(
            admission
                .decide(
                    request(
                        s,
                        "{\"release\":\"other-1\",\"environment\":\"dv\",\"overrides\":{\"parameters\":{\"replicas\":\"two\"}}}"))
                .getAllowed())
        .isTrue();
  }

  static AdmissionRequest request(KubernetesSerialization s, String spec) {
    Object obj =
        s.unmarshal(
            "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"ReleaseBinding\",\"metadata\":{\"name\":\"api-dv\",\"namespace\":\"app-shop\"},\"spec\":"
                + spec
                + "}",
            Map.class);
    return new AdmissionRequestBuilder()
        .withUid("1")
        .withOperation("CREATE")
        .withNamespace("app-shop")
        .withName("api-dv")
        .withObject(obj)
        .build();
  }
}
