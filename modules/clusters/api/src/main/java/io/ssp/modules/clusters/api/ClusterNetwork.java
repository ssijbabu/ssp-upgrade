package io.ssp.modules.clusters.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;

/** Pod and service networks for a cluster. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ClusterNetwork {

  private List<String> pods = new ArrayList<>();

  private List<String> services = new ArrayList<>();

  private String serviceDomain;

  public List<String> getPods() {
    return pods;
  }

  public void setPods(List<String> pods) {
    this.pods = pods;
  }

  public List<String> getServices() {
    return services;
  }

  public void setServices(List<String> services) {
    this.services = services;
  }

  public String getServiceDomain() {
    return serviceDomain;
  }

  public void setServiceDomain(String serviceDomain) {
    this.serviceDomain = serviceDomain;
  }
}
