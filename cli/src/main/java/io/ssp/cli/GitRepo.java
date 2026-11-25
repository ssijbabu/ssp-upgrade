package io.ssp.cli;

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
 * credential is involved.
 *
 * <p>Pull requests are opened with {@code gh} for GitHub remotes, and with the Gitea API (token in
 * {@code GITEA_TOKEN}) for Gitea remotes such as the local fixture. Otherwise the branch is pushed
 * and the user opens the pull request.
 */
public class GitRepo {

  private final Path dir;

  public GitRepo(Path dir) {
    this.dir = dir.toAbsolutePath().normalize();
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
    if (ref.isPresent() && ref.get().host().equals("github.com") && onPath("gh")) {
      return run(List.of(
              "gh", "pr", "create", "--base", base, "--head", branch, "--title", title, "--body",
              body))
          .trim();
    }
    String token = System.getenv("GITEA_TOKEN");
    if (ref.isPresent() && token != null && !token.isBlank()) {
      return openGiteaPullRequest(ref.get(), token, branch, base, title, body);
    }
    return "Pushed branch "
        + branch
        + ". Open a pull request against "
        + base
        + " in "
        + remote
        + ".";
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

  private static String run(List<String> cmd) throws IOException, InterruptedException {
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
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
