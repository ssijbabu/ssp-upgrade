package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.kubernetes.api.model.Condition;
import java.util.ArrayList;
import java.util.List;

/** Conditions and the generation they describe; extended by each kind's status. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class BasicStatus {

  public Long observedGeneration;

  public List<Condition> conditions = new ArrayList<>();
}
