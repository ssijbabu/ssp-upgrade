package io.ssp.modules.clusters.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Required;

/** A value for one ClusterClass variable. The value can be any JSON. */
public class ClusterVariable {

  @Required private String name;

  @PreserveUnknownFields private JsonNode value;

  public ClusterVariable() {}

  public ClusterVariable(String name, JsonNode value) {
    this.name = name;
    this.value = value;
  }

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public JsonNode getValue() {
    return value;
  }

  public void setValue(JsonNode value) {
    this.value = value;
  }
}
