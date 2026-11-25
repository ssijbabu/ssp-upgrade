package io.ssp.core.modules;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.ModuleDefinition;
import io.ssp.api.modules.ModuleDefinitionSpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.Test;

/** The module manager's pure parts: definitions, resolution, rollback limits, artifacts. */
class ModuleManagerTest {

  static Artifact artifact(String moduleYaml) {
    return new Artifact("r", "sha256:x", moduleYaml, null, Map.of());
  }

  @Test
  void platformObjectsOfTheHubOrAnotherModuleAreNotTakenOver() {
    GenericKubernetesResource role = new GenericKubernetesResource();
    role.setKind("ClusterRole");
    role.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder().withName("kindnet").build());
    GenericKubernetesResource kinds = new GenericKubernetesResource();
    kinds.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder().withName("kindnet").build());
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> Installer.refuseTakeover(role, kinds, "clusters-local"))
        .hasMessageContaining("ClusterRole kindnet exists and is not a module's");
    kinds.getMetadata().setLabels(Map.of("ssp.io/module", "networking"));
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> Installer.refuseTakeover(role, kinds, "clusters-local"))
        .hasMessageContaining("module networking's");
    kinds.getMetadata().setLabels(Map.of("ssp.io/module", "clusters-local"));
    Installer.refuseTakeover(role, kinds, "clusters-local");
  }

  @Test
  void addOnsGetTheStacksValues() {
    String text = "domain: ${SSP_TRUST_DOMAIN}\nhub: ${SSP_HUB_HOST}:30081\nshell: ${HOME}\n";
    String out =
        Installer.substitute(
            text,
            Map.of("SSP_TRUST_DOMAIN", "np.ssp.internal", "SSP_HUB_HOST", "hub-control-plane"),
            "x");
    assertThat(out)
        .isEqualTo("domain: np.ssp.internal\nhub: hub-control-plane:30081\nshell: ${HOME}\n");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> Installer.substitute(text, Map.of("SSP_HUB_HOST", "h"), "ssp-spire"))
        .hasMessageContaining("ssp-spire needs SSP_TRUST_DOMAIN");
  }

  @Test
  void everyStackVariableAnAddOnUsesIsOneTheStackProvides() throws Exception {
    // hack/identity.sh (the platform install, in production) writes these to ssp-trust-roots.
    var provided =
        java.util.Set.of(
            "SSP_SPIRE_BUNDLE_B64",
            "SSP_FULCIO_CHAIN_B64",
            "SSP_TSA_CHAIN_B64",
            "SSP_TRUSTED_ROOT_B64",
            "SSP_HUB_HOST",
            "SSP_TRUST_DOMAIN",
            "SSP_TRUST_DOMAIN_REGEX");
    try (Stream<Path> files = Files.walk(Path.of("../modules"))) {
      for (Path f :
          files
              .filter(
                  x -> x.toString().contains("/package/addons/") && x.toString().endsWith(".yaml"))
              .toList()) {
        var m = Installer.STACK_VARIABLE.matcher(Files.readString(f));
        while (m.find()) {
          assertThat(provided).as(f + " uses " + m.group(1)).contains(m.group(1));
        }
      }
    }
  }

  @Test
  void everyFirstPartyModuleYamlIsAValidDefinition() throws Exception {
    List<Path> files;
    try (Stream<Path> s = Files.walk(Path.of("../modules"))) {
      files = s.filter(p -> p.endsWith(Path.of("package", "module.yaml"))).toList();
    }
    assertThat(files).hasSizeGreaterThanOrEqualTo(17);
    for (Path p : files) {
      ModuleDefinition d = Installer.parseDefinition(artifact(Files.readString(p)));
      assertThat(d.getSpec().version).as(p.toString()).matches(ModuleDefinitionSpec.SEMVER);
      assertThat(d.getMetadata().getName())
          .as(p.toString())
          .isEqualTo(p.getParent().getParent().getFileName().toString().replace("controller", ""));
      for (ModuleDefinitionSpec.Gate g : d.getSpec().planes.control.readinessGates) {
        assertThat(g.condition).as(p + " gate").contains("/");
      }
      if (!d.getSpec().planes.control.renderHooks.isEmpty()) {
        assertThat(d.getSpec().planes.control.api).as(p + " hooks need an api").isNotNull();
      }
    }
  }

  static ModuleDefinitionSpec def(String yaml) {
    return Installer.parseDefinition(artifact(yaml)).getSpec();
  }

  @Test
  void resolutionChecksCoreModulesConflictsStacksAndSettings() {
    ModuleDefinitionSpec alerts =
        def(
            """
            apiVersion: ssp.io/v1alpha1
            kind: ModuleDefinition
            metadata: {name: alerts}
            spec:
              version: 1.0.0
              stacks: [np]
              requires:
                core: ">=1.2.0 <2.0.0"
                modules:
                  - {name: observability, version: ">=1.0.0"}
                  - {name: networking, optional: true, version: ">=2.0.0"}
              conflicts: [legacy-alerts]
            """);
    var ok = new Resolution.Hub("1.3.0", "np", Map.of("observability", "1.1.0"));
    assertThat(Resolution.problems("alerts", alerts, ok, null, null)).isEmpty();
    var hub =
        new Resolution.Hub("1.0.0", "pr", Map.of("networking", "1.0.0", "legacy-alerts", "1.0.0"));
    assertThat(Resolution.problems("alerts", alerts, hub, null, null))
        .anyMatch(s -> s.contains("stack pr"))
        .anyMatch(s -> s.contains("needs core"))
        .anyMatch(s -> s.contains("module observability"))
        .anyMatch(s -> s.contains("networking >=2.0.0"))
        .anyMatch(s -> s.contains("conflicts with module legacy-alerts"));
    JsonNode schema =
        Serialization.unmarshal(
            "{\"type\":\"object\",\"properties\":{\"mode\":{\"type\":\"string\",\"enum\":[\"hpa\",\"keda\"]}}}",
            JsonNode.class);
    JsonNode bad = Serialization.unmarshal("{\"mode\":\"x\"}", JsonNode.class);
    assertThat(Resolution.problems("alerts", alerts, ok, bad, schema))
        .anyMatch(s -> s.startsWith("config:"));
    // A Module without spec.config is valid (it takes the defaults).
    assertThat(Resolution.problems("alerts", alerts, ok, null, schema)).isEmpty();
  }

  @Test
  void aRollbackGoesOnlyAsFarAsTheRunningVersionAllows() {
    ModuleDefinitionSpec running =
        def(
            "apiVersion: ssp.io/v1alpha1\nkind: ModuleDefinition\nmetadata: {name: m}\nspec: {version: 1.4.0, rollbackTo: \">=1.3.0\"}\n");
    assertThat(Resolution.rollbackProblem("1.4.0", "1.5.0", running)).as("an upgrade").isNull();
    assertThat(Resolution.rollbackProblem("1.4.0", "1.3.2", running)).isNull();
    assertThat(Resolution.rollbackProblem("1.4.0", "1.2.0", running)).contains("not supported");
  }

  @Test
  void dependentsAreTheModulesThatNeedOne() {
    ModuleDefinitionSpec alerts =
        def(
            "apiVersion: ssp.io/v1alpha1\nkind: ModuleDefinition\nmetadata: {name: alerts}\nspec: {version: 1.0.0, requires: {modules: [{name: observability}]}}\n");
    ModuleDefinitionSpec build =
        def(
            "apiVersion: ssp.io/v1alpha1\nkind: ModuleDefinition\nmetadata: {name: build}\nspec: {version: 1.0.0, requires: {modules: [{name: observability, optional: true}]}}\n");
    Map<String, ModuleDefinitionSpec> enabled = new LinkedHashMap<>();
    enabled.put("alerts", alerts);
    enabled.put("build", build);
    assertThat(Resolution.dependents("observability", enabled)).containsExactly("alerts");
  }

  @Test
  void artifactFoldersAreUnpackedUnderTheirNameAndGlobbed() throws Exception {
    ByteArrayOutputStream tgz = new ByteArrayOutputStream();
    try (TarArchiveOutputStream tar =
        new TarArchiveOutputStream(new GzipCompressorOutputStream(tgz))) {
      for (String name :
          List.of("portal/views/a.yaml", "portal/views/b.yaml", "portal/forms/f.yaml")) {
        byte[] b = ("kind: View # " + name).getBytes(StandardCharsets.UTF_8);
        TarArchiveEntry e = new TarArchiveEntry(name);
        e.setSize(b.length);
        tar.putArchiveEntry(e);
        tar.write(b);
        tar.closeArchiveEntry();
      }
    }
    Map<String, byte[]> files = new LinkedHashMap<>();
    OciClient.untar(tgz.toByteArray(), "portal", files);
    Artifact a = new Artifact("r", "sha256:x", "", null, files);
    assertThat(a.expand(List.of("portal/views/*.yaml")))
        .containsExactly("portal/views/a.yaml", "portal/views/b.yaml");
    assertThat(a.text("./portal/forms/f.yaml")).contains("portal/forms/f.yaml");
  }

  @Test
  void configSchemaIsReadFromThePackagedChart() throws Exception {
    // module.yaml says chart/values.schema.json; helm package puts it under the chart's name.
    ByteArrayOutputStream tgz = new ByteArrayOutputStream();
    try (TarArchiveOutputStream tar =
        new TarArchiveOutputStream(new GzipCompressorOutputStream(tgz))) {
      for (String name :
          List.of("ssp-module-build/Chart.yaml", "ssp-module-build/values.schema.json")) {
        byte[] b = ("{\"file\": \"" + name + "\"}").getBytes(StandardCharsets.UTF_8);
        TarArchiveEntry e = new TarArchiveEntry(name);
        e.setSize(b.length);
        tar.putArchiveEntry(e);
        tar.write(b);
        tar.closeArchiveEntry();
      }
    }
    Artifact a = new Artifact("r", "sha256:x", "", tgz.toByteArray(), Map.of());
    assertThat(a.text("chart/values.schema.json")).contains("ssp-module-build/values.schema.json");
    assertThat(a.text("chart/missing.json")).isNull();
    assertThat(new Artifact("r", "sha256:x", "", null, Map.of()).text("chart/values.schema.json"))
        .isNull();
  }

  @Test
  void addOnsForSomeClusterTypesGetTheirOwnPlacement() {
    io.ssp.api.modules.Module m = new io.ssp.api.modules.Module();
    m.setMetadata(
        new io.fabric8.kubernetes.api.model.ObjectMetaBuilder()
            .withName("build")
            .withUid("u")
            .build());
    GenericKubernetesResource p =
        Installer.placement("ssp-module-build-argo", List.of("local-build"), m);
    assertThat(Serialization.asJson(p)).contains("\"ssp.io/cluster-type\"").contains("local-build");
    GenericKubernetesResource cma = new GenericKubernetesResource();
    Installer.usePlacement(cma, "ssp-module-build-argo");
    assertThat(Serialization.asJson(cma))
        .contains("\"type\":\"Placements\"")
        .contains("ssp-module-build-argo");
  }
}
