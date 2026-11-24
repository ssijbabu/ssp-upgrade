package io.ssp.modules.alerts;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The alert rules of a component and their state (was part of the observer's tests). */
class AlertsResourceTest {

  @Test
  void alertRulesOfTheComponentWithTheirState() throws Exception {
    var rules =
        new com.fasterxml.jackson.databind.ObjectMapper()
            .readTree(
                """
                {"data":{"groups":[{"rules":[
                  {"name":"MemLeak","query":"x > 90e6","duration":60,"state":"firing","health":"ok",
                   "labels":{"severity":"critical","ssp_application":"checkout","ssp_component":"inventory","ssp_environment":"dv"},
                   "annotations":{"summary":"leaking"},
                   "alerts":[{"state":"firing","activeAt":"2026-11-23T20:29:00Z","value":"1.04e+08"}]},
                  {"name":"MemLeak","query":"x > 90e6","duration":60,"state":"inactive","health":"ok",
                   "labels":{"severity":"critical","ssp_application":"checkout","ssp_component":"inventory","ssp_environment":"te"},
                   "alerts":[]},
                  {"name":"Other","query":"y","state":"firing",
                   "labels":{"ssp_application":"checkout","ssp_component":"orders","ssp_environment":"dv"}}
                ]}]}}
                """);
    var all = AlertsResource.alertRules(rules, "checkout", "inventory", null);
    assertThat(all).extracting(AlertsResource.AlertRule::environment).containsExactly("dv", "te");
    var dv = all.get(0);
    assertThat(dv.state()).isEqualTo("firing");
    assertThat(dv.severity()).isEqualTo("critical");
    assertThat(dv.summary()).isEqualTo("leaking");
    assertThat(dv.forSeconds()).isEqualTo(60.0);
    assertThat(dv.activeAt()).isEqualTo("2026-11-23T20:29:00Z");
    assertThat(all.get(1).state()).isEqualTo("inactive");
    assertThat(AlertsResource.alertRules(rules, "checkout", "inventory", "te")).hasSize(1);
  }
}
