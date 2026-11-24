package io.ssp.core.release;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Read-only delivery (what an adopting binding gets: the production-stack module asks for it). */
class DeliveryTest {

  @Test
  @SuppressWarnings("unchecked")
  void anAdoptedDeliveryOnlyReads() {
    GenericKubernetesResource mwrs = new GenericKubernetesResource();
    mwrs.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder().withName("web-dv").build());
    mwrs.setAdditionalProperty(
        "spec",
        new java.util.LinkedHashMap<>(
            Map.of(
                "manifestWorkTemplate",
                new java.util.LinkedHashMap<>(
                    Map.of(
                        "manifestConfigs",
                        List.of(
                            Map.of(
                                "resourceIdentifier",
                                Map.of("name", "web"),
                                "feedbackRules",
                                List.of())))))));
    Delivery.readOnly(mwrs);
    var template =
        (Map<String, Object>)
            ((Map<String, Object>) mwrs.getAdditionalProperties().get("spec"))
                .get("manifestWorkTemplate");
    assertThat((List<Map<String, Object>>) template.get("manifestConfigs"))
        .allSatisfy(c -> assertThat(c.get("updateStrategy")).isEqualTo(Map.of("type", "ReadOnly")));
    assertThat(template.get("deleteOption")).isEqualTo(Map.of("propagationPolicy", "Orphan"));
  }
}
