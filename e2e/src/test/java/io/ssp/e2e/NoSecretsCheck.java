package io.ssp.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.Namespace;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Constants;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * SR-5 (plan week 11): no Kubernetes Secret in application paths. Runs after every end-to-end test
 * class (registered for all of them in META-INF/services): it fails if a Secret exists in an
 * application's hub namespace ({@code app-*}) or in an application namespace on any cluster.
 * Applications authenticate with their SPIFFE identity, and the platform's own Secrets live in
 * platform namespaces.
 */
public class NoSecretsCheck implements AfterAllCallback {

  @Override
  public void afterAll(ExtensionContext context) {
    if (!Boolean.parseBoolean(System.getProperty("ssp.e2e.no-secrets-check", "true"))) {
      return;
    }
    assertThat(secretsInApplicationPaths(new LocalHub()))
        .as("Secrets in application namespaces (SR-5)")
        .isEmpty();
  }

  static List<String> secretsInApplicationPaths(LocalHub hub) {
    List<String> found = new ArrayList<>();
    try (KubernetesClient client = hub.client()) {
      for (Namespace ns : client.namespaces().list().getItems()) {
        String name = ns.getMetadata().getName();
        if (name.startsWith(Constants.APPLICATION_NAMESPACE_PREFIX)) {
          names(client, name).forEach(s -> found.add("hub/" + name + "/" + s));
        }
      }
    }
    for (String cluster : hub.clusters()) {
      try (KubernetesClient client = hub.cluster(cluster)) {
        for (Namespace ns :
            client.namespaces().withLabel(Constants.LABEL_APPLICATION).list().getItems()) {
          String name = ns.getMetadata().getName();
          names(client, name).forEach(s -> found.add(cluster + "/" + name + "/" + s));
        }
      }
    }
    return found;
  }

  private static List<String> names(KubernetesClient client, String namespace) {
    return client.secrets().inNamespace(namespace).list().getItems().stream()
        .map(Secret::getMetadata)
        .map(m -> m.getName())
        .toList();
  }
}
