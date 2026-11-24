package io.ssp.controllers.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.ws.rs.WebApplicationException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ObserverResourceTest {

  @Test
  void selectorsUseTheOtlpLabelNames() {
    assertThat(ObserverResource.selector("checkout", "checkout-api", null, "="))
        .isEqualTo("{ssp_application=\"checkout\",ssp_component=\"checkout-api\"}");
    assertThat(ObserverResource.selector("checkout", "checkout-api", "dv", "="))
        .endsWith(",ssp_environment=\"dv\"}");
  }

  @Test
  void namesCannotInjectIntoQueries() {
    assertThatThrownBy(() -> ObserverResource.selector("checkout\"} or {x=\"", "api", null, "="))
        .isInstanceOf(WebApplicationException.class);
  }

  @Test
  void durations() {
    assertThat(ObserverResource.duration("30m")).isEqualTo(Duration.ofMinutes(30));
    assertThat(ObserverResource.duration("2d")).isEqualTo(Duration.ofDays(2));
    assertThatThrownBy(() -> ObserverResource.duration("forever"))
        .isInstanceOf(WebApplicationException.class);
  }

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
    var all = ObserverResource.alertRules(rules, "checkout", "inventory", null);
    assertThat(all).extracting(ObserverResource.AlertRule::environment).containsExactly("dv", "te");
    var dv = all.get(0);
    assertThat(dv.state()).isEqualTo("firing");
    assertThat(dv.severity()).isEqualTo("critical");
    assertThat(dv.summary()).isEqualTo("leaking");
    assertThat(dv.forSeconds()).isEqualTo(60.0);
    assertThat(dv.activeAt()).isEqualTo("2026-11-23T20:29:00Z");
    assertThat(all.get(1).state()).isEqualTo("inactive");
    assertThat(ObserverResource.alertRules(rules, "checkout", "inventory", "te")).hasSize(1);
  }
}
