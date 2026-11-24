package io.ssp.core.admission;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.ExtensionSchema;
import io.ssp.api.modules.ExtensionSchemaSpec;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ExtensionAdmissionTest {

  static JsonNode json(String s) {
    return Serialization.unmarshal(s, JsonNode.class);
  }

  static ExtensionSchema schema(String kind, String section, String openApi) {
    ExtensionSchema s = new ExtensionSchema();
    ExtensionSchemaSpec spec = new ExtensionSchemaSpec();
    spec.module = section;
    spec.kind = kind;
    spec.section = section;
    ExtensionSchemaSpec.Version v = new ExtensionSchemaSpec.Version();
    v.name = "v1";
    v.openAPIV3Schema = json(openApi);
    spec.versions.add(v);
    s.setSpec(spec);
    return s;
  }

  final ExtensionAdmission admission =
      new ExtensionAdmission(
          () -> Set.of("build"),
          name ->
              Map.of(
                      "component.build",
                      schema(
                          "Component",
                          "build",
                          "{\"type\":\"object\",\"required\":[\"template\"],\"properties\":{\"template\":{\"type\":\"string\"}}}"))
                  .get(name));

  @Test
  void aValidSectionOfAnEnabledModuleIsAllowed() {
    assertThat(
            admission.sections(
                "Component", json("{\"build\":{\"template\":\"dockerfile\"}}"), null))
        .isEmpty();
  }

  @Test
  void aSectionIsCheckedAgainstTheModulesSchema() {
    assertThat(admission.sections("Component", json("{\"build\":{\"path\":\"x\"}}"), null))
        .containsExactly(
            "spec.extensions.build: template: is required",
            "spec.extensions.build: path: unknown field");
  }

  @Test
  void aSectionOfAModuleThatIsNotEnabledIsRefusedUnlessItDidNotChange() {
    JsonNode ext = json("{\"networking\":{\"dependencies\":[]}}");
    assertThat(admission.sections("Workload", ext, null))
        .singleElement()
        .asString()
        .contains("module networking is not enabled");
    assertThat(admission.sections("Workload", ext, ext)).isEmpty();
  }

  @Test
  void aSectionForAKindTheModuleDoesNotExtendIsRefused() {
    assertThat(admission.sections("Environment", json("{\"build\":{}}"), null))
        .singleElement()
        .asString()
        .contains("has no section for Environment");
  }

  @Test
  void aModuleMayChangeOnlyItsOwnStatusSectionAndConditions() {
    JsonNode old =
        json(
            "{\"status\":{\"release\":\"r1\",\"conditions\":[{\"type\":\"Ready\",\"status\":\"True\"}]}}");
    JsonNode own =
        json(
            "{\"status\":{\"release\":\"r1\",\"conditions\":[{\"type\":\"Ready\",\"status\":\"True\"},"
                + "{\"type\":\"networking.ssp.io/Connected\",\"status\":\"True\"}],\"extensions\":{\"networking\":{\"endpoints\":[]}}}}");
    assertThat(ExtensionAdmission.statusOwnership("networking", old, own)).isEmpty();
    JsonNode core =
        json(
            "{\"status\":{\"release\":\"r2\",\"conditions\":[{\"type\":\"Ready\",\"status\":\"True\"}]}}");
    assertThat(ExtensionAdmission.statusOwnership("networking", old, core)).hasSize(1);
    JsonNode other =
        json(
            "{\"status\":{\"release\":\"r1\",\"conditions\":[{\"type\":\"Ready\",\"status\":\"True\"}],\"extensions\":{\"build\":{}}}}");
    assertThat(ExtensionAdmission.statusOwnership("networking", old, other)).hasSize(1);
  }
}
