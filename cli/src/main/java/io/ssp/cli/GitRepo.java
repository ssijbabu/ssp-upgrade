package io.ssp.cli;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.git.GitHost;
import io.ssp.api.git.GitHostSpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Proposes a file change as a pull request, using the user's own Git login. No platform bot
 * credential is involved (ADR-015 decision 6).
 *
 * <p>The checkout's remote names its Git host: the hub's {@link GitHost} whose url, alias or web
 * URL it is under. The pull request is opened with that host's tool: {@code gh} (GitHub), {@code
 * glab} (GitLab), {@code az repos} (Azure DevOps), or the Gitea API with the token in {@code
 * GITEA_TOKEN}. Without a matching host, github.com remotes use {@code gh} and others Gitea when
 * {@code GITEA_TOKEN} is set. Otherwise the branch is pushed and the user opens the pull request.
 */
public class GitRepo {

  private final Path dir;
  private final List<GitHost> hosts;

  public GitRepo(Path dir) {
    this(dir, List.of());
  }

  public GitRepo(Path dir, List<GitHost> hosts) {
    this.dir = dir.toAbsolutePath().normalize();
    this.hosts = hosts == null ? List.of() : hosts;
  }

  /** A checkout, with the Git hosts of the current hub (none when the hub cannot be read). */
  public static GitRepo on(Path dir, KubernetesClient client) {
    try {
      return new GitRepo(dir, client.resources(GitHost.class).list().getItems());
    } catch (RuntimeException e) {
      return new GitRepo(dir);
    }
  }

  /** Writes a new file (or replaces one) on a branch from {@code base} and proposes it. */
  public String proposeFile(
      String relativePath,
      String content,
      String branch,
      String base,
      String title,
      String body,
      boolean push)
      throws IOException, InterruptedException {
    return proposeEdit(relativePath, existing -> content, branch, base, title, body, push);
  }

  /**
   * Changes a file on a branch from {@code base} and proposes it. {@code edit} receives the file's
   * content on {@code base} (null if it does not exist) and returns the new content.
   */
  public String proposeEdit(
      String relativePath,
      UnaryOperator<String> edit,
      String branch,
      String base,
      String title,
      String body,
      boolean push)
      throws IOException, InterruptedException {
    return proposeEdits(java.util.Map.of(relativePath, edit), branch, base, title, body, push);
  }

  /** Like {@link #proposeEdit}, for several files in one commit. */
  public String proposeEdits(
      java.util.Map<String, UnaryOperator<String>> edits,
      String branch,
      String base,
      String title,
      String body,
      boolean push)
      throws IOException, InterruptedException {
    git("rev-parse", "--is-inside-work-tree");
    if (!git("status", "--porcelain").isBlank()) {
      throw new IllegalStateException(
          "the checkout at " + dir + " has uncommitted changes; commit or stash them first");
    }
    boolean hasRemote = !git("remote").isBlank();
    if (hasRemote) {
      git("fetch", "origin", base);
      git("checkout", "-B", branch, "origin/" + base);
    } else {
      git("checkout", "-B", branch);
    }
    for (var e : new java.util.TreeMap<>(edits).entrySet()) {
      Path file = dir.resolve(e.getKey());
      String existing = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
      String content = e.getValue().apply(existing);
      Files.createDirectories(file.getParent());
      Files.writeString(file, content, StandardCharsets.UTF_8);
      git("add", e.getKey());
    }
    if (git("status", "--porcelain").isBlank()) {
      // The same change is already there (a release exported twice, a request made again).
      throw new IOException(
          "nothing to change: "
              + String.join(", ", new java.util.TreeSet<>(edits.keySet()))
              + " already hold this in the repository ("
              + title
              + ")");
    }
    git("commit", "-m", title, "-m", body);
    if (!push || !hasRemote) {
      return "Committed "
          + String.join(", ", new java.util.TreeSet<>(edits.keySet()))
          + " on local branch "
          + branch
          + ". Push it and open a pull request against "
          + base
          + ".";
    }
    git("push", "-u", "origin", branch, "--force-with-lease");

    String remote = git("remote", "get-url", "origin").trim();
    Optional<RemoteRef> ref = RemoteRef.parse(remote);
    String provider = provider(remote, hosts);
    if (provider == null && ref.isPresent() && ref.get().host().equals("github.com")) {
      provider = GitHostSpec.GITHUB;
    }
    String token = System.getenv("GITEA_TOKEN");
    if (provider == null && token != null && !token.isBlank()) {
      provider = GitHostSpec.GITEA;
    }
    String pushed =
        "Pushed branch " + branch + ". Open a pull request against " + base + " in " + remote;
    if (provider == null) {
      return pushed + ".";
    }
    switch (provider) {
      case GitHostSpec.GITHUB -> {
        if (!onPath("gh")) {
          return pushed + ", or install the GitHub CLI and run gh auth login to have it opened.";
        }
        return run(List.of(
                "gh", "pr", "create", "--base", base, "--head", branch, "--title", title, "--body",
                body))
            .trim();
      }
      case GitHostSpec.GITLAB -> {
        if (!onPath("glab")) {
          return pushed + ", or install the GitLab CLI and run glab auth login to have it opened.";
        }
        return run(List.of(
                "glab",
                "mr",
                "create",
                "--source-branch",
                branch,
                "--target-branch",
                base,
                "--title",
                title,
                "--description",
                body,
                "--yes"))
            .trim();
      }
      case GitHostSpec.AZURE_DEVOPS -> {
        if (!onPath("az")) {
          return pushed
              + ", or install the Azure CLI with the azure-devops extension and run az login to"
              + " have it opened.";
        }
        return run(List.of(
                "az",
                "repos",
                "pr",
                "create",
                "--detect",
                "true",
                "--source-branch",
                branch,
                "--target-branch",
                base,
                "--title",
                title,
                "--description",
                body,
                "--query",
                "url",
                "--output",
                "tsv"))
            .trim();
      }
      default -> {
        if (ref.isEmpty() || token == null || token.isBlank()) {
          return pushed + ", or set GITEA_TOKEN (a Gitea token) to have it opened.";
        }
        return openGiteaPullRequest(ref.get(), token, branch, base, title, body);
      }
    }
  }

  /** The provider of the GitHost the remote is on (url, alias or web URL), or null. */
  static String provider(String remote, List<GitHost> hosts) {
    String r = normalise(remote);
    String best = null;
    int length = -1;
    for (GitHost h : hosts) {
      if (h.getSpec() == null) {
        continue;
      }
      List<String> bases = new ArrayList<>();
      if (h.getSpec().url != null) {
        bases.add(h.getSpec().url);
      }
      if (h.getSpec().webUrl != null) {
        bases.add(h.getSpec().webUrl);
      }
      if (h.getSpec().aliases != null) {
        bases.addAll(h.getSpec().aliases);
      }
      for (String b : bases) {
        String n = normalise(b);
        if (r.startsWith(n + "/") && n.length() > length) {
          length = n.length();
          best = h.getSpec().provider;
        }
      }
    }
    return best;
  }

  /** Lower-case scheme and host, no credentials, no trailing slash or .git. */
  static String normalise(String url) {
    String u = url.trim().replaceFirst("^(https?://)[^@/]+@", "$1");
    int scheme = u.indexOf("://");
    if (scheme > 0) {
      int slash = u.indexOf('/', scheme + 3);
      String head = slash < 0 ? u : u.substring(0, slash);
      u = head.toLowerCase(java.util.Locale.ROOT) + (slash < 0 ? "" : u.substring(slash));
    }
    u = u.replaceAll("/+$", "");
    return u.endsWith(".git") ? u.substring(0, u.length() - 4) : u;
  }

  private String openGiteaPullRequest(
      RemoteRef ref, String token, String branch, String base, String title, String body)
      throws IOException, InterruptedException {
    String api = ref.webBase() + "/api/v1/repos/" + ref.owner() + "/" + ref.repo() + "/pulls";
    String json =
        "{\"head\":%s,\"base\":%s,\"title\":%s,\"body\":%s}"
            .formatted(quote(branch), quote(base), quote(title), quote(body));
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(api))
            .header("Authorization", "token " + token)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
    HttpResponse<String> response =
        HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() / 100 != 2) {
      throw new IOException(
          "Gitea refused the pull request (" + response.statusCode() + "): " + response.body());
    }
    Matcher m =
        Pattern.compile("\"html_url\"\\s*:\\s*\"([^\"]+/pulls/\\d+)\"").matcher(response.body());
    return m.find() ? "Opened " + m.group(1) : "Opened a pull request from " + branch;
  }

  private String git(String... args) throws IOException, InterruptedException {
    List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toString()));
    cmd.addAll(List.of(args));
    return run(cmd);
  }

  private String run(List<String> cmd) throws IOException, InterruptedException {
    // In the checkout: gh, glab and az find the repository from it.
    Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (p.waitFor() != 0) {
      throw new IOException(String.join(" ", cmd) + " failed:\n" + out);
    }
    return out;
  }

  private static boolean onPath(String program) {
    String path = System.getenv("PATH");
    if (path == null) {
      return false;
    }
    for (String d : path.split(java.io.File.pathSeparator)) {
      if (Files.isExecutable(Path.of(d, program))) {
        return true;
      }
    }
    return false;
  }

  private static String quote(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
  }

  /** Host, owner and repository parsed from an HTTPS or SSH remote URL. */
  public record RemoteRef(String scheme, String host, String port, String owner, String repo) {

    private static final Pattern HTTP =
        Pattern.compile("^(https?)://(?:[^@/]+@)?([^/:]+)(?::(\\d+))?/(.+)/([^/]+?)(?:\\.git)?/?$");
    private static final Pattern SSH =
        Pattern.compile("^(?:ssh://)?git@([^:/]+)[:/](.+)/([^/]+?)(?:\\.git)?$");

    public static Optional<RemoteRef> parse(String url) {
      Matcher m = HTTP.matcher(url);
      if (m.matches()) {
        return Optional.of(
            new RemoteRef(m.group(1), m.group(2), m.group(3), m.group(4), m.group(5)));
      }
      m = SSH.matcher(url);
      if (m.matches()) {
        return Optional.of(new RemoteRef("https", m.group(1), null, m.group(2), m.group(3)));
      }
      return Optional.empty();
    }

    public String webBase() {
      return scheme + "://" + host + (port == null ? "" : ":" + port);
    }
  }
}
