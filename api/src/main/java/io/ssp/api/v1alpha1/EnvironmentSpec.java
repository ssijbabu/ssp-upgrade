package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Default;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import io.fabric8.kubernetes.api.model.LabelSelector;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "!self.production || self.stack == 'pr'",
    message = "a production environment must be in the pr stack")
public class EnvironmentSpec {

  @Default("np")
  @Pattern("^(np|pr)$")
  @JsonPropertyDescription("Stack: np (non-production) or pr (production).")
  public String stack = "np";

  @Default("false")
  @JsonPropertyDescription(
      "Production environments need Operator approval for every change (SR-9).")
  public boolean production;

  @JsonPropertyDescription(
      "Extra selector over ManagedCluster labels. SSP always adds ssp.io/environment=<name>.")
  public LabelSelector clusterSelector;

  @JsonPropertyDescription("Gateway that external endpoints attach to.")
  public Gateway gateway;

  @JsonPropertyDescription(
      "Gateway for internal endpoints: reachable from every cluster of the environment, not from"
          + " outside (plan week 17).")
  public Gateway internalGateway;

  @JsonPropertyDescription("Alert switches for this environment (plan week 23).")
  public Alerting alerting;

  /** Per-environment switches for alert rules and incidents. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Alerting {
    @JsonPropertyDescription("Whether the teams' alert rules are evaluated here (default true).")
    public Boolean rules;

    @JsonPropertyDescription(
        "Whether a firing alert opens an incident on the binding (default false).")
    public Boolean incidents;

    public boolean rulesOn() {
      return rules == null || rules;
    }

    public boolean incidentsOn() {
      return incidents != null && incidents;
    }
  }

  @JsonPropertyDescription(
      "Production: images are rebuilt from the release's recorded commit on this stack's build"
          + " cluster, and the rebuilt image runs (no image crosses between stacks, SR-3).")
  public boolean rebuild;

  @Size(max = 20)
  @JsonPropertyDescription(
      "When new releases may roll out. Empty: any time. A binding to a new release outside every"
          + " window waits (Pending) until one opens; what runs keeps running.")
  public List<ChangeWindow> changeWindows = new ArrayList<>();

  /** A recurring window, for example Tuesday to Thursday 09:00 to 16:00 Europe/Amsterdam. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @ValidationRule(
      value =
          "!has(self.days) || self.days.all(d, d in ['Mon','Tue','Wed','Thu','Fri','Sat','Sun'])",
      message = "days are Mon, Tue, Wed, Thu, Fri, Sat or Sun")
  public static class ChangeWindow {
    @Size(max = 7)
    @JsonPropertyDescription(
        "Days the window opens: Mon, Tue, Wed, Thu, Fri, Sat, Sun. Empty: every day.")
    public List<String> days = new ArrayList<>();

    @Required
    @Pattern("^([01][0-9]|2[0-3]):[0-5][0-9]$")
    @JsonPropertyDescription("Opens at, HH:MM in timeZone.")
    public String start;

    @Required
    @Pattern("^([01][0-9]|2[0-3]):[0-5][0-9]$")
    @JsonPropertyDescription("Closes at, HH:MM in timeZone; before start means the next day.")
    public String end;

    @JsonPropertyDescription("IANA time zone, for example Europe/Amsterdam (default UTC).")
    public String timeZone;
  }

  /** The gateway on each cluster of the environment. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Gateway {
    public String name;
    public String namespace;

    @JsonPropertyDescription("Base host name; endpoints get <app>-<component>.<host>.")
    public String host;
  }
}
