package io.ssp.sdk.git;

import io.ssp.api.git.GitHost;
import io.ssp.api.git.PlatformRepositories;
import io.ssp.api.git.PlatformRepositoriesSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Which host a repository is on (ADR-015 decisions 3 and 4), from the stack's {@link GitHost}s and
 * {@link PlatformRepositories}. Pure: callers pass the objects in.
 */
public final class GitHosts {

  private final List<GitHost> hosts;
  private final PlatformRepositories platform;

  public GitHosts(List<GitHost> hosts, PlatformRepositories platform) {
    this.hosts = hosts == null ? List.of() : List.copyOf(hosts);
    this.platform = platform;
  }

  public List<GitHost> hosts() {
    return hosts;
  }

  public Optional<GitHost> host(String name) {
    return hosts.stream().filter(h -> h.getMetadata().getName().equals(name)).findFirst();
  }

  /** A repository of a role (fleet, platform, releases), or empty when the stack names none. */
  public Optional<RepoRef> role(String role) {
    if (platform == null || platform.getSpec() == null) {
      return Optional.empty();
    }
    PlatformRepositoriesSpec.Repository r = platform.getSpec().role(role);
    return r == null ? Optional.empty() : Optional.of(new RepoRef(r.host, r.name, r.branch));
  }

  /**
   * The host of a repository URL and the repository's name under it: the named host if given,
   * otherwise the host whose url or alias is the longest prefix. Empty when none matches.
   */
  public Optional<RepoRef> forUrl(String url, String branch, String explicitHost) {
    if (url == null) {
      return Optional.empty();
    }
    String u = normalise(url);
    String bestHost = null;
    String bestName = null;
    int best = -1;
    for (GitHost h : hosts) {
      if (explicitHost != null && !explicitHost.equals(h.getMetadata().getName())) {
        continue;
      }
      for (String base : bases(h)) {
        String b = normalise(base);
        if (u.startsWith(b + "/") && b.length() > best) {
          best = b.length();
          bestHost = h.getMetadata().getName();
          bestName = u.substring(b.length() + 1);
        }
      }
    }
    return bestHost == null || bestName.isEmpty()
        ? Optional.empty()
        : Optional.of(new RepoRef(bestHost, bestName, branch == null ? "main" : branch));
  }

  /** Whether a team may keep application repositories on a host. */
  public static boolean allows(GitHost host, String team) {
    if (host.getSpec() == null || host.getSpec().applications == null) {
      return true;
    }
    List<String> teams = host.getSpec().applications.teams;
    return teams == null || teams.isEmpty() || teams.contains("*") || teams.contains(team);
  }

  /** The URL Flux and git clone use for a repository on its host. */
  public static String cloneUrl(GitHost host, String repo) {
    return host.getSpec().url + "/" + repo + ".git";
  }

  /** Fills a link template from GitHostStatus.links ({repo}, {ref}, {path}, {number}). */
  public static String link(String template, String repo, String ref, String path, Integer number) {
    if (template == null) {
      return null;
    }
    return template
        .replace("{repo}", repo == null ? "" : repo)
        .replace("{ref}", ref == null ? "main" : ref)
        .replace("{path}", path == null ? "" : path.replaceFirst("^/", ""))
        .replace("{number}", number == null ? "" : number.toString());
  }

  static List<String> bases(GitHost h) {
    List<String> out = new ArrayList<>();
    if (h.getSpec() == null) {
      return out;
    }
    if (h.getSpec().url != null) {
      out.add(h.getSpec().url);
    }
    if (h.getSpec().aliases != null) {
      out.addAll(h.getSpec().aliases);
    }
    return out;
  }

  /** Lower-case scheme and host, no credentials, no trailing slash or .git. */
  static String normalise(String url) {
    String u = url.trim();
    u = u.replaceFirst("^(https?://)[^@/]+@", "$1");
    int scheme = u.indexOf("://");
    if (scheme > 0) {
      int slash = u.indexOf('/', scheme + 3);
      String head = slash < 0 ? u : u.substring(0, slash);
      u = head.toLowerCase(Locale.ROOT) + (slash < 0 ? "" : u.substring(slash));
    }
    u = u.replaceAll("/+$", "");
    if (u.endsWith(".git")) {
      u = u.substring(0, u.length() - 4);
    }
    return u;
  }

  /** A repository on a host. */
  public record RepoRef(String host, String name, String branch) {
    public RepoRef {
      branch = branch == null ? "main" : branch;
    }
  }
}
