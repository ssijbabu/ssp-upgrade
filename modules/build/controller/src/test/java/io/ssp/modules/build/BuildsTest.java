package io.ssp.modules.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildTemplate;
import io.ssp.api.v1alpha1.ComponentSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BuildsTest {

  static final BuildSettings LOCAL =
      new BuildSettings() {
        public String pushRegistry() {
          return "hub-control-plane:30500";
        }

        public String pullRegistry() {
          return "localhost:5000";
        }

        public Optional<String> gitUrlRewrite() {
          return Optional.of("gitea-http.gitea.svc.cluster.local:3000=hub-control-plane:30300");
        }
      };

  static BuildRun run() {
    return Serialization.unmarshal(
        "{\"apiVersion\":\"ssp.io/v1alpha1\",\"kind\":\"BuildRun\",\"metadata\":{\"name\":\"api-0123456\",\"namespace\":\"app-checkout\"},"
            + "\"spec\":{\"component\":\"api\",\"revision\":\"0123456789abcdef0123456789abcdef01234567\"}}",
        BuildRun.class);
  }

  static Builds.Input input(String params) throws Exception {
    BuildTemplate t =
        Serialization.unmarshal(
            Files.readString(Path.of("../package/platform/build-templates/dockerfile.yaml")),
            BuildTemplate.class);
    io.ssp.modules.build.api.BuildSpec b = new io.ssp.modules.build.api.BuildSpec();
    b.template = "dockerfile";
    b.path = "services/api";
    b.parameters = params == null ? null : Serialization.unmarshal(params, JsonNode.class);
    return new Builds.Input(
        "checkout",
        run(),
        b,
        "http://gitea-http.gitea.svc.cluster.local:3000/ssp/checkout.git",
        t.getSpec(),
        LOCAL);
  }

  @Test
  void rendersTheDockerfileTemplate() throws Exception {
    JsonNode wf = Builds.workflow(input(null));
    assertThat(wf.at("/metadata/name").asText()).isEqualTo("build-checkout-api-0123456");
    assertThat(wf.at("/metadata/namespace").asText()).isEqualTo("ssp-builds");
    assertThat(wf.at("/spec/serviceAccountName").asText()).isEqualTo("ssp-build-runner");
    JsonNode tpl = wf.at("/spec/templates/0");
    assertThat(tpl.at("/initContainers/0/args/0").asText())
        .isEqualTo(
            "git clone --quiet 'http://hub-control-plane:30300/ssp/checkout.git' /workspace/src && cd /workspace/src && git checkout --quiet '0123456789abcdef0123456789abcdef01234567'");
    assertThat(tpl.at("/initContainers/1/args").toString())
        .contains(
            "--context=dir:///workspace/src/services/api", "--dockerfile=Dockerfile",
            "--destination=hub-control-plane:30500/checkout/api:0123456789ab",
                "--cache-repo=hub-control-plane:30500/cache/checkout/api");
    // Signed keylessly, by digest, once kaniko has pushed it.
    assertThat(tpl.at("/container/args/0").asText())
        .startsWith("cosign sign --yes --oidc-provider=spiffe")
        .endsWith("\"hub-control-plane:30500/checkout/api@$(cat /workspace/digest)\"");
    assertThat(tpl.at("/container/volumeMounts").toString()).contains("/spiffe-workload-api");
    assertThat(wf.at("/metadata/labels/ssp.io~1build-run").asText()).isEqualTo("api-0123456");
  }

  @Test
  void validatesTheBuildParameters() throws Exception {
    assertThat(
            Builds.workflow(input("{\"dockerfile\":\"Dockerfile.prod\"}"))
                .at("/spec/templates/0/initContainers/1/args")
                .toString())
        .contains("--dockerfile=Dockerfile.prod");
    assertThatThrownBy(() -> Builds.workflow(input("{\"dockerfil\":\"x\"}")))
        .hasMessage("build parameters: dockerfil: unknown field");
  }

  @Test
  @SuppressWarnings("unchecked")
  void theWorkRunsAsTheBuilderAndReportsTheDigest() throws Exception {
    GenericKubernetesResource w =
        Builds.work("checkout", run(), "np-build", Builds.workflow(input(null)));
    Map<String, Object> spec = (Map<String, Object>) w.getAdditionalProperties().get("spec");
    assertThat(spec.get("deleteOption")).isEqualTo(Map.of("propagationPolicy", "Orphan"));
    assertThat(Serialization.asJson(spec.get("executor")))
        .contains("\"namespace\":\"ssp-builds\"", "\"name\":\"ssp-builder\"");
    assertThat(w.getMetadata().getNamespace()).isEqualTo("np-build");

    w.setAdditionalProperty(
        "status",
        Map.of(
            "resourceStatus",
            Map.of(
                "manifests",
                List.of(
                    Map.of(
                        "statusFeedback",
                        Map.of(
                            "values",
                            List.of(
                                Map.of(
                                    "name",
                                    "phase",
                                    "fieldValue",
                                    Map.of("type", "String", "string", "Succeeded")),
                                Map.of(
                                    "name",
                                    "digest",
                                    "fieldValue",
                                    Map.of("type", "String", "string", "sha256:abc")))))))));
    assertThat(Builds.feedback(w))
        .containsEntry("phase", "Succeeded")
        .containsEntry("digest", "sha256:abc");
  }

  @Test
  void namesFitAndRewriteOnlyWhatIsConfigured() {
    BuildRun long_ = run();
    long_.getMetadata().setName("a".repeat(70));
    assertThat(Builds.name("checkout", long_)).hasSizeLessThanOrEqualTo(63);
    assertThat(LOCAL.gitUrl("https://github.com/x/y.git")).isEqualTo("https://github.com/x/y.git");
  }
}
