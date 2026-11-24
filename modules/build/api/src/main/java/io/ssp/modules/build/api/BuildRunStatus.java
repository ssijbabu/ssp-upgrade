package io.ssp.modules.build.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class BuildRunStatus extends BasicStatus {

  /** Pending, Running, Succeeded, Failed. */
  public String phase;

  /** The built image by digest, once pushed. */
  public String image;

  /** The build cluster and the workflow on it. */
  public String cluster;

  public String workflow;

  public String startedAt;

  public String finishedAt;

  public String message;
}
