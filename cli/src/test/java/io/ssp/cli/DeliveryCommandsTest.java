package io.ssp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.util.List;
import org.junit.jupiter.api.Test;

class DeliveryCommandsTest {

  static final Component COMPONENT =
      Serialization.unmarshal(
          """
          {"apiVersion":"ssp.io/v1alpha1","kind":"Component","metadata":{"name":"api","namespace":"app-shop"},
           "spec":{"type":"web-service","traits":[{"name":"autoscaler"}]},
           "status":{"latestRelease":"api-2","conditions":[{"type":"Released","status":"True","message":"api-2"}]}}\
          """,
          Component.class);

  static ComponentRelease release(String name, String image, String created) {
    return Serialization.unmarshal(
        ("""
        {"apiVersion":"ssp.io/v1alpha1","kind":"ComponentRelease","metadata":{"name":"%s","creationTimestamp":"%s","labels":{"ssp.io/component":"api"}},
         "spec":{"component":"api","componentType":{"name":"web-service","spec":{}},"workload":{"component":"api","container":{"image":"%s"}}}}\
        """)
            .formatted(name, created, image),
        ComponentRelease.class);
  }

  static final ReleaseBinding BINDING =
      Serialization.unmarshal(
          """
          {"apiVersion":"ssp.io/v1alpha1","kind":"ReleaseBinding","metadata":{"name":"api-dv"},
           "spec":{"component":"api","environment":"dv","state":"Active"},
           "status":{"release":"api-2","placement":"api-dv","manifestWorkReplicaSet":"api-dv",
            "conditions":[{"type":"Ready","status":"False"}],
            "clusters":[{"name":"payments-dv","state":"Progressing","available":false,"message":"0/1 replicas available"}]}}\
          """,
          ReleaseBinding.class);

  @Test
  void statusListsReleasesNewestFirstAndBindingsWithTheirClusters() {
    String out =
        DeliveryCommands.describe(
            COMPONENT,
            List.of(
                release("api-1", "img:1", "2026-01-01T00:00:00Z"),
                release("api-2", "img:2", "2026-01-02T00:00:00Z")),
            List.of(BINDING));
    assertThat(out)
        .contains(
            "Type:        web-service", "Traits:      autoscaler", "Released:    True (api-2)");
    assertThat(out.indexOf("* api-2")).isLessThan(out.indexOf("  api-1"));
    assertThat(out)
        .contains(
            "api-dv",
            "api-2 (latest)",
            "Clusters:",
            "payments-dv",
            "Progressing",
            "0/1 replicas available");
  }

  @Test
  void treeShowsEachClustersObjects() {
    GenericKubernetesResource work =
        Serialization.unmarshal(
            """
            {"apiVersion":"work.open-cluster-management.io/v1","kind":"ManifestWork","metadata":{"name":"api-dv-x","namespace":"payments-dv"},
             "status":{"resourceStatus":{"manifests":[
               {"resourceMeta":{"kind":"Deployment","name":"api"},"conditions":[{"type":"Applied","status":"True"},{"type":"Available","status":"False"}]},
               {"resourceMeta":{"kind":"Service","name":"api"},"conditions":[{"type":"Applied","status":"True"}]}]}}}\
            """,
            GenericKubernetesResource.class);
    String out = DeliveryCommands.tree(BINDING, List.of(work));
    assertThat(out)
        .contains(
            "api-dv  env=dv release=api-2 ready=False",
            "├─ Placement api-dv",
            "└─ cluster payments-dv",
            "├─ Deployment api Applied=True Available=False",
            "└─ Service api Applied=True");
  }
}
