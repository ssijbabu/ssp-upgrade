package io.ssp.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The few Gitea calls modules need (was the portal backend's gitea.ts): read a file, and open a
 * pull request that adds or changes files in one commit.
 */
public class GitHost {
  public record Change(String path, UnaryOperator<String> content) {}

  public record PullRequest(int number, String url, String branch) {}

  private final String base;
  private final String org;
  private final String token;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  public GitHost(String url, String org, String token) {
    this.base = url.replaceAll("/$", "") + "/api/v1";
    this.org = org;
    this.token = token;
  }

  public String file(String repo, String path) throws IOException {
    JsonNode f =
        call("GET", "/repos/" + org + "/" + repo + "/contents/" + path + "?ref=main", null, true);
    return f == null
        ? null
        : new String(
            Base64.getMimeDecoder().decode(f.path("content").asText()), StandardCharsets.UTF_8);
  }

  String sha(String repo, String path) throws IOException {
    JsonNode f =
        call("GET", "/repos/" + org + "/" + repo + "/contents/" + path + "?ref=main", null, true);
    return f == null ? null : f.path("sha").asText();
  }

  public PullRequest pullRequest(
      String repo, String branch, List<Change> changes, String title, String body)
      throws IOException {
    String b = branch;
    for (int i = 2;
        call("GET", "/repos/" + org + "/" + repo + "/branches/" + b, null, true) != null;
        i++) {
      b = branch + "-" + i;
    }
    ObjectNode commit = Serialization.jsonMapper().createObjectNode();
    commit.put("branch", "main");
    commit.put("new_branch", b);
    commit.put("message", title);
    ArrayNode files = commit.putArray("files");
    for (Change c : changes) {
      String current = file(repo, c.path());
      String next = c.content().apply(current);
      if (next == null || next.equals(current)) {
        continue;
      }
      ObjectNode f = files.addObject();
      f.put("operation", current == null ? "create" : "update");
      f.put("path", c.path());
      f.put("content", Base64.getEncoder().encodeToString(next.getBytes(StandardCharsets.UTF_8)));
      if (current != null) {
        f.put("sha", sha(repo, c.path()));
      }
    }
    if (files.isEmpty()) {
      throw new IOException("nothing to change: the files already say this");
    }
    call("POST", "/repos/" + org + "/" + repo + "/contents", commit, false);
    ObjectNode pr = Serialization.jsonMapper().createObjectNode();
    pr.put("head", b);
    pr.put("base", "main");
    pr.put("title", title);
    pr.put("body", body);
    JsonNode created = call("POST", "/repos/" + org + "/" + repo + "/pulls", pr, false);
    return new PullRequest(created.path("number").asInt(), created.path("html_url").asText(), b);
  }

  private JsonNode call(String method, String path, JsonNode body, boolean missingIsNull)
      throws IOException {
    HttpRequest.Builder r =
        HttpRequest.newBuilder(URI.create(base + path))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", "token " + token)
            .header("Content-Type", "application/json");
    r =
        body == null
            ? r.method(method, HttpRequest.BodyPublishers.noBody())
            : r.method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
    try {
      HttpResponse<String> res = http.send(r.build(), HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() == 404 && missingIsNull) {
        return null;
      }
      if (res.statusCode() >= 300) {
        throw new IOException(
            "Gitea " + method + " " + path + ": " + res.statusCode() + " " + res.body());
      }
      return res.body().isBlank() ? null : Serialization.jsonMapper().readTree(res.body());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted", e);
    }
  }
}
