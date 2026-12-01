package io.ssp.api.git;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.ssp.api.v1alpha1.BasicStatus;
import java.util.ArrayList;
import java.util.List;

/**
 * Each approval rule as the host enforces it, and whether production may trust the repositories.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PlatformRepositoriesStatus extends BasicStatus {

  /** Condition: every approval rule and production integrity are in place. */
  public static final String POLICY_ENFORCED = "PolicyEnforced";

  public List<ApprovalState> approvals = new ArrayList<>();

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class ApprovalState {
    public String repository;
    public String path;

    /** native (the host's own rules) or ssp-check (the ssp/approval status check). */
    public String enforcedBy;

    public boolean enforced;

    /** What is missing, when not enforced. */
    public String message;
  }
}
