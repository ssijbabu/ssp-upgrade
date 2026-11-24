package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApplicationStatus extends BasicStatus {

  /** The hub namespace, {@code app-<name>}. */
  public String namespace;

  /** Cluster sets bound into the namespace. */
  public List<String> boundClusterSets = new ArrayList<>();

  /** Clusters the application's namespace was rendered on. */
  public List<String> clusters = new ArrayList<>();
}
