package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class EnvironmentStatus extends BasicStatus {

  /** Registered clusters that match the environment. */
  public List<String> clusters = new ArrayList<>();
}
