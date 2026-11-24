package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ComponentStatus extends BasicStatus {

  /** The newest ComponentRelease of this component. */
  public String latestRelease;

  /** The revision of the application's repository last built automatically. */
  public String lastBuiltRevision;

  /** The newest BuildRun of this component. */
  public String latestBuild;
}
