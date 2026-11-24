package io.ssp.api.v1alpha1;


import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The operator framework adds its finalizer with server-side apply of a <em>new</em> object of the
 * kind. If that object had a default spec, the apply would set those defaults on the real object
 * and take ownership of them (seen on Application: spec.clusterSets reset to []; on
 * KubernetesCluster: spec.size and spec.stack owned by the controller). So no kind may create a
 * spec in its constructor.
 */
class NewObjectsHaveNoSpecTest {

  @Test
  void aNewObjectSerializesWithoutSpec() throws Exception {
    List<Class<? extends CustomResource<?, ?>>> kinds =
        List.of(
            Application.class,
            ApplicationType.class,
            ClusterComponentType.class,
            ClusterTrait.class,
            ClusterType.class,
            Component.class,
            ComponentRelease.class,
            Environment.class,
            KubernetesCluster.class,
            PromotionPath.class,
            ReleaseBinding.class,
            Workload.class);
    for (var kind : kinds) {
      CustomResource<?, ?> o = kind.getConstructor().newInstance();
      assertThat(o.getSpec()).as(kind.getSimpleName()).isNull();
      assertThat(Serialization.asJson(o)).as(kind.getSimpleName()).doesNotContain("\"spec\"");
    }
  }
}
