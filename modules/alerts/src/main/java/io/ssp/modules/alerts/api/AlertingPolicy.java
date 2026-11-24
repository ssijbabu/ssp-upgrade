package io.ssp.modules.alerts.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Required;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import java.util.ArrayList;
import java.util.List;

/**
 * Alerting for one environment (ADR-013 contract 2: policy attachment). Replaces {@code
 * Environment.spec.alerting} of v1beta1. Cluster-scoped, like environments.
 */
@Group("alerts.ssp.io")
@Version("v1")
@Kind("AlertingPolicy")
@Singular("alertingpolicy")
@Plural("alertingpolicies")
public class AlertingPolicy
    extends CustomResource<AlertingPolicy.Spec, io.ssp.api.v1alpha1.BasicStatus> {

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Spec {
    @Required public TargetRef targetRef;

    @JsonPropertyDescription("Whether the teams' alert rules are evaluated here (default true).")
    public Boolean rules;

    @JsonPropertyDescription(
        "Whether a firing alert opens an incident on the binding (default false).")
    public Boolean incidents;

    @JsonPropertyDescription("Alertmanager receivers for this environment's alerts.")
    public List<Receiver> receivers = new ArrayList<>();

    public boolean rulesOn() {
      return rules == null || rules;
    }

    public boolean incidentsOn() {
      return incidents != null && incidents;
    }
  }

  public static class TargetRef {
    public String group = "ssp.io";
    public String kind = "Environment";
    @Required public String name;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Receiver {
    @Required public String name;
    public String webhook;
  }
}
