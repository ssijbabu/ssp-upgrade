package io.ssp.modules.git.gitea;

import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.git.GitHost;
import io.ssp.api.git.GitHostSpec;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** The Gitea hosts of this stack, and a client for each from its GitHost and token. */
@ApplicationScoped
public class Hosts {

  /** Where GitHost secrets live (GitHostSpec.Auth.secretRef). */
  static final String SECRET_NAMESPACE = "ssp-system";

  private final KubernetesClient client;

  @ConfigProperty(name = "ssp.git.secret-namespace", defaultValue = SECRET_NAMESPACE)
  String secretNamespace = SECRET_NAMESPACE;

  public Hosts(KubernetesClient client) {
    this.client = client;
  }

  /** The GitHosts this provider serves. */
  public List<GitHost> list() {
    return client.resources(GitHost.class).list().getItems().stream()
        .filter(h -> h.getSpec() != null && GitHostSpec.GITEA.equals(h.getSpec().provider))
        .toList();
  }

  public GitHost get(String name) throws IOException {
    GitHost h = client.resources(GitHost.class).withName(name).get();
    if (h == null) {
      throw new IOException("no GitHost " + name);
    }
    if (!GitHostSpec.GITEA.equals(h.getSpec().provider)) {
      throw new IOException(
          "GitHost " + name + " is a " + h.getSpec().provider + " host, not a Gitea host");
    }
    return h;
  }

  public GiteaClient client(String name) throws IOException {
    return client(get(name));
  }

  public GiteaClient client(GitHost h) throws IOException {
    String[] so = serverAndOrg(h.getSpec().url);
    return new GiteaClient(so[0], so[1], token(h), h.getSpec().webUrl);
  }

  /** http://gitea:3000/ssp -> [http://gitea:3000, ssp]. Gitea has no nested organisations. */
  static String[] serverAndOrg(String url) {
    String u = url.replaceAll("/+$", "");
    int slash = u.lastIndexOf('/');
    if (slash < u.indexOf("://") + 3) {
      throw new IllegalArgumentException(
          "a Gitea host's url names the organisation, for example http://gitea:3000/ssp: " + url);
    }
    return new String[] {u.substring(0, slash), u.substring(slash + 1)};
  }

  private String token(GitHost h) throws IOException {
    var auth = h.getSpec().auth;
    if (auth == null || auth.secretRef == null) {
      return null;
    }
    Secret s = client.secrets().inNamespace(secretNamespace).withName(auth.secretRef.name).get();
    if (s == null || s.getData() == null || !s.getData().containsKey("token")) {
      throw new IOException(
          "GitHost "
              + h.getMetadata().getName()
              + ": Secret "
              + secretNamespace
              + "/"
              + auth.secretRef.name
              + " has no key token");
    }
    return new String(Base64.getDecoder().decode(s.getData().get("token")), StandardCharsets.UTF_8)
        .trim();
  }
}
