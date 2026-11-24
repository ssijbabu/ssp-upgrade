package io.ssp.e2e;

import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildTemplate;
import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.networking.api.ClusterEndpointType;
import io.ssp.modules.resources.api.ClusterResourceType;
import io.ssp.modules.resources.api.Resource;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.GenericKubernetesResourceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Plan week 25 (days 121 and 122): every SSP object reads the same through ssp.io/v1alpha1 and
 * ssp.io/v1beta1, and an object written as v1beta1 reads back as v1alpha1.
 */
@Tag("pr")
class ConversionIT {

  static final LocalHub hub = new LocalHub();
  static final Map<String, Object> CREATES =
      Map.of(
          "template",
          Map.of("apiVersion", "v1", "kind", "ConfigMap", "metadata", Map.of("name", "e2e")));

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ClusterType",
        "KubernetesCluster",
        "Application",
        "ApplicationType",
        "Environment",
        "PromotionPath",
        "ClusterComponentType",
        "ClusterTrait",
        "ClusterEndpointType",
        "ClusterResourceType",
        "BuildTemplate",
        "Component",
        "Workload",
        "ComponentRelease",
        "ReleaseBinding",
        "BuildRun",
        "Resource"
      })
  void everyAlphaObjectReadsTheSameAsBeta(String kind) {
    try (KubernetesClient c = hub.client()) {
      List<GenericKubernetesResource> alpha =
          c.genericKubernetesResources("ssp.io/v1alpha1", kind).inAnyNamespace().list().getItems();
      List<GenericKubernetesResource> beta =
          c.genericKubernetesResources("ssp.io/v1beta1", kind).inAnyNamespace().list().getItems();
      assertThat(beta).hasSameSizeAs(alpha);
      Map<String, Object> betaSpecs = new java.util.HashMap<>();
      beta.forEach(b -> betaSpecs.put(key(b), b.getAdditionalProperties().get("spec")));
      for (GenericKubernetesResource a : alpha) {
        assertThat(betaSpecs.get(key(a)))
            .as(kind + " " + key(a))
            .isEqualTo(a.getAdditionalProperties().get("spec"));
      }
    }
  }

  @Test
  void anObjectWrittenAsBetaReadsAsAlpha() {
    try (KubernetesClient c = hub.client()) {
      GenericKubernetesResource trait =
          new GenericKubernetesResourceBuilder()
              .withApiVersion("ssp.io/v1beta1")
              .withKind("ClusterTrait")
              .withNewMetadata()
              .withName("e2e-beta-trait")
              .endMetadata()
              .withAdditionalProperties(Map.of("spec", Map.of("creates", List.of(CREATES))))
              .build();
      c.resource(trait).create();
      try {
        GenericKubernetesResource read =
            c.genericKubernetesResources("ssp.io/v1alpha1", "ClusterTrait")
                .withName("e2e-beta-trait")
                .get();
        assertThat(read.getApiVersion()).isEqualTo("ssp.io/v1alpha1");
        assertThat(read.getAdditionalProperties().get("spec"))
            .isEqualTo(Map.of("creates", List.of(CREATES)));
      } finally {
        c.genericKubernetesResources("ssp.io/v1beta1", "ClusterTrait")
            .withName("e2e-beta-trait")
            .delete();
      }
    }
  }

  static String key(GenericKubernetesResource r) {
    return r.getMetadata().getNamespace() + "/" + r.getMetadata().getName();
  }
}
