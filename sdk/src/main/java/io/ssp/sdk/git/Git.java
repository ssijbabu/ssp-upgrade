package io.ssp.sdk.git;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.git.GitHost;
import io.ssp.api.git.GitProviderRegistration;
import io.ssp.api.git.PlatformRepositories;
import io.ssp.api.v1alpha1.Application;
import io.ssp.sdk.git.GitHosts.RepoRef;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The router of ADR-015 decision 6 for Java callers (core and modules): finds a repository's host,
 * and calls that host's provider module over the {@link GitApi}. No caller talks to a Git host's
 * API itself.
 */
public class Git {

  /** The roles of PlatformRepositories. */
  public static final String FLEET = "fleet";

  public static final String PLATFORM = "platform";
  public static final String RELEASES = "releases";

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  /**
   * A change to one file: the function gets the current content (null: none) and answers the new.
   */
  public record Change(String path, UnaryOperator<String> content, boolean delete) {
    public Change(String path, UnaryOperator<String> content) {
      this(path, content, false);
    }

    public static Change delete(String path) {
      return new Change(path, existing -> null, true);
    }
  }

  /** Thrown when the provider says there is nothing to change (HTTP 409). */
  public static class NothingToChange extends IOException {
    public NothingToChange(String message) {
      super(message);
    }
  }

  private final KubernetesClient client;

  public Git(KubernetesClient client) {
    this.client = client;
  }

  /** The stack's hosts and platform repositories, read now. */
  public GitHosts hosts() {
    return new GitHosts(
        client.resources(GitHost.class).list().getItems(),
        client.resources(PlatformRepositories.class).withName(PlatformRepositories.NAME).get());
  }

  /** The repository of a role (fleet, platform, releases). */
  public RepoRef role(String role) throws IOException {
    return hosts()
        .role(role)
        .orElseThrow(() ->
            new IOException("PlatformRepositories \"default\" names no " + role + " repository"));
  }

  /** The application's own repository on its host. */
  public RepoRef application(Application app) throws IOException {
    var r = app.getSpec().repository;
    if (r == null || r.url == null) {
      throw new IOException("application " + app.getMetadata().getName() + " has no repository");
    }
    return hosts()
        .forUrl(r.url, r.branch, r.host)
        .orElseThrow(() ->
            new IOException(
                "no GitHost for "
                    + r.url
                    + (r.host == null ? "" : " (host " + r.host + ")")
                    + ": add one, or correct the repository URL"));
  }

  /** A file's content, or null when it does not exist. */
  public String file(RepoRef repo, String path) throws IOException {
    GitApi.FileRequest req = new GitApi.FileRequest();
    req.host = repo.host();
    req.repo = repo.name();
    req.path = path;
    req.ref = repo.branch();
    GitApi.FileContent f = post(repo.host(), GitApi.FILE, req, GitApi.FileContent.class);
    return f.exists ? f.content : null;
  }

  /**
   * Opens a pull request with the changes on a new branch from the repository's branch. Changes
   * that leave a file as it is are left out; when none is left, {@link NothingToChange}.
   */
  public GitApi.PullRequest pullRequest(
      RepoRef repo, String branch, List<Change> changes, String title, String body)
      throws IOException {
    GitApi.PullRequestRequest req = new GitApi.PullRequestRequest();
    req.host = repo.host();
    req.repo = repo.name();
    req.base = repo.branch();
    req.branch = branch;
    req.title = title;
    req.body = body == null ? "" : body;
    for (Change c : changes) {
      String current = file(repo, c.path());
      if (c.delete()) {
        if (current != null) {
          req.files.add(new GitApi.FileChange(c.path(), null, true));
        }
        continue;
      }
      String next = c.content().apply(current);
      if (next == null || next.equals(current)) {
        continue;
      }
      req.files.add(new GitApi.FileChange(c.path(), next, false));
    }
    if (req.files.isEmpty()) {
      throw new NothingToChange("nothing to change: the files already say this");
    }
    return post(repo.host(), GitApi.PULL_REQUEST, req, GitApi.PullRequest.class);
  }

  /** Open pull requests of a repository. */
  public List<GitApi.PullRequest> openPullRequests(RepoRef repo) throws IOException {
    GitApi.RepositoryRequest req = new GitApi.RepositoryRequest();
    req.host = repo.host();
    req.repo = repo.name();
    req.state = "open";
    return new ArrayList<>(
        post(repo.host(), GitApi.PULL_REQUESTS, req, GitApi.PullRequests.class).items);
  }

  /** The provider base URL of a host: its provider's registered service. */
  String base(String hostName) throws IOException {
    GitHost host = client.resources(GitHost.class).withName(hostName).get();
    if (host == null) {
      throw new IOException("no GitHost " + hostName);
    }
    GitProviderRegistration reg =
        client.resources(GitProviderRegistration.class).withName(host.getSpec().provider).get();
    if (reg == null || reg.getSpec() == null || reg.getSpec().service == null) {
      throw new IOException(
          "GitHost "
              + hostName
              + " needs the "
              + host.getSpec().provider
              + " provider (module git-"
              + host.getSpec().provider
              + "), which is not enabled");
    }
    var s = reg.getSpec().service;
    return "http://" + s.name + "." + s.namespace + ".svc:" + s.port;
  }

  <T> T post(String host, String path, Object body, Class<T> type) throws IOException {
    String base = base(host);
    try {
      HttpRequest req =
          HttpRequest.newBuilder(URI.create(base + path))
              .timeout(Duration.ofSeconds(60))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(Serialization.asJson(body)))
              .build();
      HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() == 409) {
        throw new NothingToChange(error(res.body()));
      }
      if (res.statusCode() >= 300) {
        throw new IOException(
            "Git host " + host + " " + path + ": " + res.statusCode() + " " + error(res.body()));
      }
      return Serialization.jsonMapper().readValue(res.body(), type);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted", e);
    }
  }

  private static String error(String body) {
    try {
      GitApi.Error e = Serialization.jsonMapper().readValue(body, GitApi.Error.class);
      return e.error == null ? body : e.error;
    } catch (IOException | RuntimeException e) {
      return body;
    }
  }
}
