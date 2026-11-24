package io.ssp.controllers.provider;

import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import jakarta.enterprise.context.ApplicationScoped;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Clients for vSphere Supervisors (VKS, plan week 13), from kubeconfig Secrets in ssp-system. A
 * client is rebuilt when its Secret changes (the token rotates).
 */
@ApplicationScoped
public class SupervisorClients {

  public static final String NAMESPACE = "ssp-system";

  private record Cached(String resourceVersion, KubernetesClient client) {}

  private final Map<String, Cached> cache = new ConcurrentHashMap<>();

  /** The Supervisor client for a Secret; throws when the Secret is missing or empty. */
  public KubernetesClient get(KubernetesClient hub, String secretName) {
    Secret secret = hub.secrets().inNamespace(NAMESPACE).withName(secretName).get();
    if (secret == null || secret.getData() == null || !secret.getData().containsKey("kubeconfig")) {
      throw new IllegalArgumentException(
          "Supervisor kubeconfig Secret "
              + NAMESPACE
              + "/"
              + secretName
              + " (key kubeconfig) not found");
    }
    String rv = secret.getMetadata().getResourceVersion();
    Cached c = cache.get(secretName);
    if (c != null && c.resourceVersion().equals(rv)) {
      return c.client();
    }
    String kubeconfig =
        new String(
            Base64.getDecoder().decode(secret.getData().get("kubeconfig")), StandardCharsets.UTF_8);
    KubernetesClient client =
        new KubernetesClientBuilder().withConfig(Config.fromKubeconfig(kubeconfig)).build();
    Cached old = cache.put(secretName, new Cached(rv, client));
    if (old != null) {
      old.client().close();
    }
    return client;
  }
}
