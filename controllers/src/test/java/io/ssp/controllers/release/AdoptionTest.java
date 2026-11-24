package io.ssp.controllers.release;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AdoptionTest {

  static ObjectNode obj(String kind, String name) {
    ObjectNode o = JsonNodeFactory.instance.objectNode();
    o.put("apiVersion", kind.equals("Deployment") ? "apps/v1" : "v1");
    o.put("kind", kind);
    o.putObject("metadata").put("name", name).put("namespace", "shop");
    return o;
  }

  @Test
  void onlyTheWorkloadsAreAdoptedInTheExistingNamespace() {
    List<ObjectNode> out =
        Delivery.adopted(
            List.of(obj("Deployment", "web"), obj("Service", "web"), obj("NetworkPolicy", "x")),
            "legacy");
    assertThat(out).hasSize(1);
    assertThat(out.getFirst().at("/metadata/namespace").asText()).isEqualTo("legacy");
  }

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
