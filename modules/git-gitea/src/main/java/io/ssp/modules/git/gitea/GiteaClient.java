package io.ssp.modules.git.gitea;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.sdk.git.GitApi;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Gitea REST calls of the Git host contract, for one organisation (was the SDK's GitHost and
 * the portal's gitea.ts). {@code server} is where the provider calls Gitea; {@code web} is where
 * browsers reach it, for links (Gitea builds its links from the host it was called at).
 */
public class GiteaClient {

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  private final String server;
  private final String org;
  private final String token;
  private final String web;

  public GiteaClient(String server, String org, String token, String web) {
    this.server = server.replaceAll("/+$", "");
    this.org = org;
    this.token = token;
    this.web = web == null ? null : web.replaceAll("/+$", "");
  }

  public String org() {
    return org;
  }

  // ---- Reads ---------------------------------------------------------------------------------

  /** Gitea's version; throws when Gitea cannot be reached. */
  public String version() throws IOException {
    return call("GET", "/version", null, false).path("version").asText();
  }

  /** Whether the organisation exists and the token (if any) is accepted. */
  public boolean orgExists() throws IOException {
    return call("GET", "/orgs/" + org, null, true) != null;
  }

  public boolean authenticated() throws IOException {
    return token != null && !token.isBlank() && call("GET", "/user", null, true) != null;
  }

  public JsonNode repository(String repo) throws IOException {
    return call("GET", repo(repo), null, true);
  }

  /** A file at a ref: content and sha, or null. */
  public FileAt file(String repo, String path, String ref) throws IOException {
    JsonNode f =
        call("GET", repo(repo) + "/contents/" + path(path) + "?ref=" + enc(ref), null, true);
    if (f == null || !f.has("content") || f.path("type").asText("file").equals("dir")) {
      return null;
    }
    return new FileAt(
        new String(
            Base64.getMimeDecoder().decode(f.path("content").asText()), StandardCharsets.UTF_8),
        f.path("sha").asText());
  }

  public record FileAt(String content, String sha) {}

  public boolean branchExists(String repo, String branch) throws IOException {
    return call("GET", repo(repo) + "/branches/" + enc(branch), null, true) != null;
  }

  /** Open pull requests with the files each changes. */
  public List<GitApi.PullRequest> openPullRequests(String repo) throws IOException {
    JsonNode prs = call("GET", repo(repo) + "/pulls?state=open&limit=50", null, false);
    List<GitApi.PullRequest> out = new ArrayList<>();
    for (JsonNode pr : prs) {
      GitApi.PullRequest p = pullRequest(pr);
      p.files = changedFiles(repo, pr.path("number").asInt());
      out.add(p);
    }
    return out;
  }

  /** Open pull requests as Gitea reports them (head sha, base), without files. */
  public JsonNode openPullRequestsRaw(String repo) throws IOException {
    return call("GET", repo(repo) + "/pulls?state=open&limit=50", null, false);
  }

  public List<String> changedFiles(String repo, int number) throws IOException {
    List<String> files = new ArrayList<>();
    for (JsonNode f : call("GET", repo(repo) + "/pulls/" + number + "/files", null, false)) {
      files.add(f.path("filename").asText());
    }
    return files;
  }

  /** Reviews of a pull request: user login, state, stale and dismissed. */
  public JsonNode reviews(String repo, int number) throws IOException {
    return call("GET", repo(repo) + "/pulls/" + number + "/reviews", null, false);
  }

  /** The branch protection rule of a branch, or null. */
  public JsonNode branchProtection(String repo, String branch) throws IOException {
    return call("GET", repo(repo) + "/branch_protections/" + enc(branch), null, true);
  }

  /** Logins of a team's members, or null when the organisation has no such team. */
  public List<String> teamMembers(String team) throws IOException {
    JsonNode found = call("GET", "/orgs/" + org + "/teams/search?q=" + enc(team), null, false);
    for (JsonNode t : found.path("data")) {
      if (t.path("name").asText().equals(team)) {
        List<String> out = new ArrayList<>();
        for (JsonNode m :
            call("GET", "/teams/" + t.path("id").asLong() + "/members", null, false)) {
          out.add(m.path("login").asText());
        }
        return out;
      }
    }
    return null;
  }

  /** Whether Gitea signs commits (it serves its public signing key). */
  public boolean signs() {
    try {
      HttpResponse<String> res =
          HTTP.send(
              request("GET", "/signing-key.gpg", null).build(),
              HttpResponse.BodyHandlers.ofString());
      return res.statusCode() == 200 && res.body().contains("BEGIN PGP PUBLIC KEY BLOCK");
    } catch (IOException e) {
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /** The commit statuses of a commit, newest first. */
  public JsonNode statuses(String repo, String sha) throws IOException {
    return call("GET", repo(repo) + "/statuses/" + sha + "?limit=50", null, false);
  }

  /**
   * A stamp per repository and per pull request of the organisation that changes with every push,
   * new pull request and merge: two cheap calls the portal repeats.
   */
  public Map<String, String> activity(List<String> only) throws IOException {
    JsonNode repos = call("GET", "/orgs/" + org + "/repos?limit=50", null, false);
    JsonNode pulls =
        call(
            "GET",
            "/repos/issues/search?owner=" + enc(org) + "&type=pulls&state=all&limit=30",
            null,
            false);
    Map<String, String> out = new LinkedHashMap<>();
    for (JsonNode r : repos) {
      String name = r.path("name").asText();
      if (only.isEmpty() || only.contains(name)) {
        out.put("repo/" + name, r.path("updated_at").asText());
      }
    }
    for (JsonNode p : pulls) {
      String name = p.path("repository").path("name").asText();
      if (only.isEmpty() || only.contains(name)) {
        out.put(
            "pull/" + name + "/" + p.path("number").asInt(),
            p.path("state").asText() + " " + p.path("updated_at").asText());
      }
    }
    return out;
  }

  // ---- Writes --------------------------------------------------------------------------------

  /**
   * Creates a branch from base with all the file changes in one commit (Gitea signs it) and opens a
   * pull request. An existing branch gets a number (-2, -3, ...). Changes that leave a file as it
   * is are dropped; when none is left, {@link NothingToChange}.
   */
  public GitApi.PullRequest pullRequest(GitApi.PullRequestRequest req) throws IOException {
    String branch = req.branch;
    for (int i = 2; branchExists(req.repo, branch); i++) {
      branch = req.branch + "-" + i;
    }
    ObjectNode commit = Serialization.jsonMapper().createObjectNode();
    commit.put("branch", req.base);
    commit.put("new_branch", branch);
    commit.put("message", req.title);
    ArrayNode files = commit.putArray("files");
    for (GitApi.FileChange c : req.files) {
      FileAt current = file(req.repo, c.path, req.base);
      if (c.delete) {
        if (current != null) {
          ObjectNode f = files.addObject();
          f.put("operation", "delete");
          f.put("path", c.path);
          f.put("sha", current.sha());
        }
        continue;
      }
      String next = c.content == null ? "" : c.content;
      if (current != null && current.content().equals(next)) {
        continue;
      }
      ObjectNode f = files.addObject();
      f.put("operation", current == null ? "create" : "update");
      f.put("path", c.path);
      f.put("content", Base64.getEncoder().encodeToString(next.getBytes(StandardCharsets.UTF_8)));
      if (current != null) {
        f.put("sha", current.sha());
      }
    }
    if (files.isEmpty()) {
      throw new NothingToChange("nothing to change: the repository already has these files");
    }
    call("POST", repo(req.repo) + "/contents", commit, false);
    ObjectNode pr = Serialization.jsonMapper().createObjectNode();
    pr.put("head", branch);
    pr.put("base", req.base);
    pr.put("title", req.title);
    pr.put("body", req.body == null ? "" : req.body);
    JsonNode created = call("POST", repo(req.repo) + "/pulls", pr, false);
    GitApi.PullRequest out = pullRequest(created);
    out.branch = branch;
    return out;
  }

  /** Creates a repository in the organisation. */
  public JsonNode createRepository(String repo, String description) throws IOException {
    ObjectNode body = Serialization.jsonMapper().createObjectNode();
    body.put("name", repo);
    body.put("description", description == null ? "" : description);
    body.put("default_branch", "main");
    body.put("auto_init", true);
    body.put("private", false);
    return call("POST", "/orgs/" + org + "/repos", body, false);
  }

  /** Posts a commit status (pending, success, failure, error). */
  public void status(String repo, String sha, String state, String context, String description)
      throws IOException {
    ObjectNode body = Serialization.jsonMapper().createObjectNode();
    body.put("state", state);
    body.put("context", context);
    body.put(
        "description", description.length() > 140 ? description.substring(0, 140) : description);
    call("POST", repo(repo) + "/statuses/" + sha, body, false);
  }

  /** Thrown when a pull request would change nothing. */
  public static class NothingToChange extends IOException {
    public NothingToChange(String message) {
      super(message);
    }
  }

  // ---- Links ---------------------------------------------------------------------------------

  /** A Gitea URL as browsers reach it. */
  public String link(String url) {
    if (web == null || url == null || url.isBlank()) {
      return url;
    }
    try {
      URI u = URI.create(url);
      URI s = URI.create(server);
      if (u.getHost() == null || !u.getHost().equals(s.getHost()) || u.getPort() != s.getPort()) {
        return url;
      }
      URI w = URI.create(web);
      String webRoot = w.getScheme() + "://" + w.getRawAuthority();
      return webRoot
          + u.getRawPath()
          + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery())
          + (u.getRawFragment() == null ? "" : "#" + u.getRawFragment());
    } catch (IllegalArgumentException e) {
      return url;
    }
  }

  /** The organisation's web address (for link templates). */
  public String webOrg() {
    String root =
        web == null
            ? server
            : URI.create(web).getScheme() + "://" + URI.create(web).getRawAuthority();
    return root + "/" + org;
  }

  // ---- Plumbing ------------------------------------------------------------------------------

  private GitApi.PullRequest pullRequest(JsonNode pr) {
    GitApi.PullRequest p = new GitApi.PullRequest();
    p.number = pr.path("number").asInt();
    p.title = pr.path("title").asText();
    p.url = link(pr.path("html_url").asText());
    p.user = pr.path("user").path("login").asText("");
    p.createdAt = pr.path("created_at").asText(null);
    p.branch = pr.path("head").path("ref").asText(null);
    return p;
  }

  private String repo(String repo) {
    return "/repos/" + org + "/" + repo;
  }

  private static String path(String path) {
    String p = path.startsWith("/") ? path.substring(1) : path;
    List<String> parts = new ArrayList<>();
    for (String s : p.split("/")) {
      parts.add(enc(s));
    }
    return String.join("/", parts);
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private HttpRequest.Builder request(String method, String path, JsonNode body) {
    HttpRequest.Builder r =
        HttpRequest.newBuilder(URI.create(server + "/api/v1" + path))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json");
    if (token != null && !token.isBlank()) {
      r.header("Authorization", "token " + token);
    }
    return body == null
        ? r.method(method, HttpRequest.BodyPublishers.noBody())
        : r.method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
  }

  JsonNode call(String method, String path, JsonNode body, boolean missingIsNull)
      throws IOException {
    try {
      HttpResponse<String> res =
          HTTP.send(request(method, path, body).build(), HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() == 404 && missingIsNull) {
        return null;
      }
      if (res.statusCode() >= 300) {
        throw new IOException(
            "Gitea " + method + " " + path + ": " + res.statusCode() + " " + res.body());
      }
      return res.body().isBlank()
          ? Serialization.jsonMapper().createObjectNode()
          : Serialization.jsonMapper().readTree(res.body());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted", e);
    }
  }
}
