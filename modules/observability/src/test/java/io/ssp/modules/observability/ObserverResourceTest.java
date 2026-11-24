package io.ssp.modules.observability;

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
}
