package io.ssp.modules.production;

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
        ProductionHooks.adopted(
            List.of(obj("Deployment", "web"), obj("Service", "web"), obj("NetworkPolicy", "x")),
            "legacy");
    assertThat(out).hasSize(1);
    assertThat(out.getFirst().at("/metadata/namespace").asText()).isEqualTo("legacy");
  }


}
