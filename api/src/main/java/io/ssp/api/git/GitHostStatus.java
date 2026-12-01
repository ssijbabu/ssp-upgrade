package io.ssp.api.git;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.ssp.api.v1alpha1.BasicStatus;
import java.util.ArrayList;
import java.util.List;

/** What the provider found: reachable or not, what it supports, and how to link to it. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class GitHostStatus extends BasicStatus {

  @JsonPropertyDescription(
      "What this host supports through its provider: pullRequests, files, repositories, events,"
          + " fluxSource, fluxNotification, approvals, signedCommits, signedArtifact.")
  public List<String> capabilities = new ArrayList<>();

  @JsonPropertyDescription("Web links, with {repo}, {ref}, {path} and {number} to fill in.")
  public Links links;

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Links {
    public String repository;
    public String file;
    public String pullRequest;
  }
}
