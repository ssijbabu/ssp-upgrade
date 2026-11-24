package io.ssp.e2e;

import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The local hub created by {@code hack/kind-up.sh}: a client for its API (context {@code kind-hub})
 * and for the Gitea fixture repositories, using the credentials in {@code .local/gitea.env}.
 */
final class LocalHub {

  static final String CONTEXT = System.getProperty("ssp.e2e.context", "kind-hub");
  static final String ORG = "ssp";

  private final Map<String, String> gitea;
  private final HttpClient http = HttpClient.newHttpClient();

  LocalHub() {
    Path root = Path.of(System.getProperty("ssp.e2e.root", ".."));
    this.gitea = readEnv(root.resolve(".local/gitea.env"));
  }

  KubernetesClient client() {
    return new KubernetesClientBuilder().withConfig(Config.autoConfigure(CONTEXT)).build();
  }

  /** The names of the clusters registered with OCM. */
  java.util.List<String> clusters() {
    try (KubernetesClient hub = client()) {
      return hub
          .genericKubernetesResources("cluster.open-cluster-management.io/v1", "ManagedCluster")
          .list()
          .getItems()
          .stream()
          .map(c -> c.getMetadata().getName())
          .sorted()
          .toList();
    }
  }

  /** A cluster's API, with the kubeconfig Cluster API keeps on the hub. */
  KubernetesClient cluster(String name) {
    try (KubernetesClient hub = client()) {
      String kubeconfig =
          new String(
              Base64.getDecoder()
                  .decode(
                      hub.secrets()
                          .inNamespace(name)
                          .withName(name + "-kubeconfig")
                          .get()
                          .getData()
                          .get("value")),
              StandardCharsets.UTF_8);
      return new KubernetesClientBuilder().withConfig(Config.fromKubeconfig(kubeconfig)).build();
    }
  }

  /** Commits a file to {@code main} as the Gitea admin (who may push to the protected branch). */
  void putFile(String repo, String path, String content, String message) {
    String sha = fileSha(repo, path);
    String body =
        "{\"branch\":\"main\",\"message\":%s,\"content\":\"%s\"%s}"
            .formatted(
                quote(message),
                Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)),
                sha == null ? "" : ",\"sha\":\"" + sha + "\"");
    send(sha == null ? "POST" : "PUT", contentsUrl(repo, path), body);
  }

  void deleteFile(String repo, String path, String message) {
    String sha = fileSha(repo, path);
    if (sha != null) {
      send(
          "DELETE",
          contentsUrl(repo, path),
          "{\"branch\":\"main\",\"message\":%s,\"sha\":\"%s\"}".formatted(quote(message), sha));
    }
  }

  /**
   * Tries to commit a file to main as the developer (not a platform engineer) and returns the HTTP
   * status: protected branches refuse it.
   */
  int putFileAsDeveloper(String repo, String path, String content, String message) {
    String body =
        "{\"branch\":\"main\",\"message\":%s,\"content\":\"%s\"}"
            .formatted(
                quote(message),
                Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
    HttpRequest req =
        HttpRequest.newBuilder(URI.create(contentsUrl(repo, path)))
            .header("Authorization", "token " + gitea.get("GITEA_DEVELOPER_TOKEN"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    try {
      return http.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /** Creates a public repository in the ssp organisation (nothing when it exists). */
  void createRepo(String repo) {
    HttpResponse<String> r =
        send("GET", gitea.get("GITEA_URL") + "/api/v1/repos/" + ORG + "/" + repo, null);
    if (r.statusCode() == 404) {
      send(
          "POST",
          gitea.get("GITEA_URL") + "/api/v1/orgs/" + ORG + "/repos",
          "{\"name\":"
              + quote(repo)
              + ",\"private\":false,\"default_branch\":\"main\",\"auto_init\":true}");
    }
  }

  void deleteRepo(String repo) {
    send("DELETE", gitea.get("GITEA_URL") + "/api/v1/repos/" + ORG + "/" + repo, null);
  }

  /** Asks Flux to fetch the repository now instead of at its next interval. */
  void reconcileNow(KubernetesClient client, String gitRepository) {
    // A merge patch: no conflict with Flux updating the object at the same time.
    client
        .genericKubernetesResources("source.toolkit.fluxcd.io/v1", "GitRepository")
        .inNamespace("flux-system")
        .withName(gitRepository)
        .patch(
            io.fabric8.kubernetes.client.dsl.base.PatchContext.of(
                io.fabric8.kubernetes.client.dsl.base.PatchType.JSON_MERGE),
            "{\"metadata\":{\"annotations\":{\"reconcile.fluxcd.io/requestedAt\":\""
                + Instant.now()
                + "\"}}}");
  }

  private String fileSha(String repo, String path) {
    HttpResponse<String> r = send("GET", contentsUrl(repo, path), null);
    if (r.statusCode() == 404) {
      return null;
    }
    Matcher m = Pattern.compile("\"sha\"\\s*:\\s*\"([0-9a-f]+)\"").matcher(r.body());
    return m.find() ? m.group(1) : null;
  }

  private String contentsUrl(String repo, String path) {
    return gitea.get("GITEA_URL") + "/api/v1/repos/" + ORG + "/" + repo + "/contents/" + path;
  }

  /** The production hub (plan week 12), context kind-pr-hub. */
  KubernetesClient prHub() {
    return new KubernetesClientBuilder()
        .withConfig(Config.autoConfigure(System.getProperty("ssp.e2e.pr-context", "kind-pr-hub")))
        .build();
  }

  /** Whether a kubeconfig context exists (the production hub is optional). */
  static boolean hasContext(String context) {
    try {
      return Config.autoConfigure(null).getContexts().stream()
          .anyMatch(c -> c.getName().equals(context));
    } catch (RuntimeException e) {
      return false;
    }
  }

  String setting(String key) {
    return gitea.get(key);
  }

  /** Open pull requests' numbers and head branches, newest first. */
  java.util.List<String[]> openPullRequests(String repo) {
    String body =
        send(
                "GET",
                gitea.get("GITEA_URL") + "/api/v1/repos/" + ORG + "/" + repo + "/pulls?state=open",
                null)
            .body();
    java.util.List<String[]> out = new java.util.ArrayList<>();
    try {
      for (var pr : io.fabric8.kubernetes.client.utils.Serialization.jsonMapper().readTree(body)) {
        out.add(new String[] {pr.path("number").asText(), pr.path("head").path("ref").asText()});
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out;
  }

  /** The Operator approves and merges a pull request; Gitea signs the merge commit. */
  void approveAndMerge(String repo, String number) {
    String base = gitea.get("GITEA_URL") + "/api/v1/repos/" + ORG + "/" + repo + "/pulls/" + number;
    send(
        "POST",
        base + "/reviews",
        "{\"event\":\"APPROVED\",\"body\":\"Approved (e2e Operator)\"}",
        "GITEA_OPERATOR_TOKEN");
    send("POST", base + "/merge", "{\"Do\":\"merge\"}", "GITEA_OPERATOR_TOKEN");
  }

  private HttpResponse<String> send(String method, String url, String body) {
    return send(method, url, body, "GITEA_ADMIN_TOKEN");
  }

  private HttpResponse<String> send(String method, String url, String body, String tokenKey) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "token " + gitea.get(tokenKey))
            .header("Content-Type", "application/json");
    b.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
    try {
      HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
      if (r.statusCode() >= 300
          && !(method.equals("GET") && r.statusCode() == 404)
          && !(method.equals("DELETE") && r.statusCode() == 404)) {
        throw new IllegalStateException(
            method + " " + url + " -> " + r.statusCode() + ": " + r.body());
      }
      return r;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private static Map<String, String> readEnv(Path file) {
    if (!Files.exists(file)) {
      throw new IllegalStateException(file + " not found: run hack/kind-up.sh first");
    }
    Map<String, String> out = new HashMap<>();
    try {
      for (String line : Files.readAllLines(file)) {
        int eq = line.indexOf('=');
        if (!line.startsWith("#") && eq > 0) {
          out.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out;
  }

  private static String quote(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }
}
