package io.ssp.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.api.v1alpha1.ApplicationType;
import java.util.List;
import org.junit.jupiter.api.Test;

class ApplicationRendererTest {

  static final ApplicationType STANDARD =
      Yaml.file("fixtures/platform/application-types/standard.yaml", ApplicationType.class);

  private final ApplicationRenderer renderer = new ApplicationRenderer();

  private List<ObjectNode> render(String envConfigs) {
    return renderer.render(
        new ApplicationRenderer.Input(
            "checkout",
            "payments",
            "dv",
            "payments-dv",
            "standard",
            STANDARD.getSpec(),
            Yaml.read(envConfigs)),
        Budget.defaults());
  }

  @Test
  void rendersTheNamespaceExecutorAndTheTypesObjects() {
    List<ObjectNode> out = render("{}");
    assertThat(out)
        .extracting(o -> o.get("kind").asText() + "/" + o.at("/metadata/name").asText())
        .containsExactly(
            "Namespace/checkout",
            "ServiceAccount/ssp-app-checkout",
            "Role/ssp-app-executor",
            "RoleBinding/ssp-app-executor",
            "ResourceQuota/ssp-quota",
            "LimitRange/ssp-defaults",
            "NetworkPolicy/ssp-default-deny",
            "NetworkPolicy/ssp-allow-same-namespace");
    ObjectNode ns = out.getFirst();
    assertThat(ns.at("/metadata/labels/pod-security.kubernetes.io~1enforce").asText())
        .isEqualTo("baseline");
    assertThat(ns.at("/metadata/labels/ssp.io~1team").asText()).isEqualTo("payments");
    assertThat(out.get(3).at("/subjects/0/name").asText()).isEqualTo("ssp-app-checkout");
    assertThat(out.get(4).at("/spec/hard/pods").asText()).isEqualTo("50");
  }

  @Test
  void environmentConfigsOverrideDefaults() {
    assertThat(render("{pods: '10'}").get(4).at("/spec/hard/pods").asText()).isEqualTo("10");
    assertThatThrownBy(() -> render("{pods: 10}"))
        .hasMessageContaining("environmentConfigs: pods: must be a string");
  }

  @Test
  void refusesObjectsOutsideTheApplicationNamespace() {
    ApplicationType t =
        Yaml.YAML.convertValue(
            Yaml.read(
                """
                spec:
                  resources:
                    - id: escape
                      template: {apiVersion: v1, kind: ConfigMap, metadata: {name: x, namespace: kube-system}}
                """),
            ApplicationType.class);
    assertThatThrownBy(() ->
            renderer.render(
                new ApplicationRenderer.Input(
                    "checkout", "payments", "dv", "c", "bad", t.getSpec(), null),
                Budget.defaults()))
        .hasMessage(
            "application type bad: ConfigMap x must be in namespace checkout, not \"kube-system\"");
  }
}
