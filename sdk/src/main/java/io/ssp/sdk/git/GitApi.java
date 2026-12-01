package io.ssp.sdk.git;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Git host contract (ADR-015 decision 5), JSON over HTTP. Every Git provider module serves it
 * for the {@link io.ssp.api.git.GitHost}s of its provider; core, modules and the portal call it
 * through {@link Git}. Every request names the host (the GitHost's name) and a repository by its
 * name under the host's url. Inside the hub's network policy; no user header.
 */
public final class GitApi {
  private GitApi() {}

  public static final String BASE = "/git/v1";

  /** Read one file at a ref. Answers {@link FileContent}. */
  public static final String FILE = BASE + "/file";

  /** Open a pull request with file changes on a new branch. Answers {@link PullRequest}. */
  public static final String PULL_REQUEST = BASE + "/pull-request";

  /**
   * Open pull requests of a repository with the files each changes. Answers {@link PullRequests}.
   */
  public static final String PULL_REQUESTS = BASE + "/pull-requests";

  /** A stamp per repository and pull request, to notice changes. Answers {@link Activity}. */
  public static final String ACTIVITY = BASE + "/activity";

  /** Whether a repository exists, and its web address. Answers {@link RepositoryInfo}. */
  public static final String REPOSITORY = BASE + "/repository";

  /** Create a repository (capability repositories). Answers {@link RepositoryInfo}. */
  public static final String CREATE_REPOSITORY = BASE + "/repository/create";

  /** The capabilities (GitHostStatus.capabilities). */
  public static final String PULL_REQUESTS_CAPABILITY = "pullRequests";

  public static final String FILES = "files";
  public static final String REPOSITORIES = "repositories";
  public static final String EVENTS = "events";
  public static final String FLUX_SOURCE = "fluxSource";
  public static final String FLUX_NOTIFICATION = "fluxNotification";
  public static final String APPROVALS = "approvals";
  public static final String SIGNED_COMMITS = "signedCommits";
  public static final String SIGNED_ARTIFACT = "signedArtifact";

  /** The status check the provider posts where the host cannot enforce an approval rule. */
  public static final String APPROVAL_CHECK = "ssp/approval";

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class FileRequest {
    public String host;
    public String repo;
    public String path;
    public String ref;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class FileContent {
    public boolean exists;
    public String content;

    /** Where browsers see it. */
    public String webUrl;
  }

  /** One file of a pull request: new content, or delete. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class FileChange {
    public String path;
    public String content;
    public boolean delete;

    public FileChange() {}

    public FileChange(String path, String content, boolean delete) {
      this.path = path;
      this.content = content;
      this.delete = delete;
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class PullRequestRequest {
    public String host;
    public String repo;

    /** The branch the pull request goes to. */
    public String base = "main";

    /** The new branch; numbered (-2, -3, ...) when it exists already. */
    public String branch;

    public String title;
    public String body = "";
    public List<FileChange> files = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class PullRequest {
    public int number;
    public String title;
    public String url;
    public String branch;
    public String user;
    public List<String> files = new ArrayList<>();
    public String createdAt;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class RepositoryRequest {
    public String host;
    public String repo;

    /** Pull requests: open (the default). */
    public String state;

    /** Create: the new repository's description. */
    public String description;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class PullRequests {
    public List<PullRequest> items = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class ActivityRequest {
    public String host;

    /** Only these repositories; empty: every repository of the host's organisation. */
    public List<String> repos = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Activity {
    /** repo/<name> and pull/<name>/<number> to a stamp that changes with every change. */
    public Map<String, String> stamps = new LinkedHashMap<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class RepositoryInfo {
    public boolean exists;
    public String webUrl;
    public String cloneUrl;
    public String defaultBranch;
  }

  /** An error answer: {"error": "..."} with a 4xx or 5xx status. 409: nothing to change. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Error {
    public String error;

    public Error() {}

    public Error(String error) {
      this.error = error;
    }
  }
}
