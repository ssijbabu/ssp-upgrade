package io.ssp.modules.resources.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ResourceStatus extends BasicStatus {

  /**
   * The outputs callers receive (also in the ConfigMap {@code <resource>-outputs} on each cluster).
   */
  public Map<String, String> outputs = new LinkedHashMap<>();

  /** Per cluster: whether the resource is ready there. */
  public List<ReleaseBindingStatus.ClusterState> clusters = new ArrayList<>();
}
