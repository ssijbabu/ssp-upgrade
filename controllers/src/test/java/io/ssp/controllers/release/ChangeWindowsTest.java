package io.ssp.controllers.release;

import static org.assertj.core.api.Assertions.assertThat;

import io.ssp.api.v1alpha1.EnvironmentSpec.ChangeWindow;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChangeWindowsTest {

  static ChangeWindow window(String start, String end, String zone, String... days) {
    ChangeWindow w = new ChangeWindow();
    w.start = start;
    w.end = end;
    w.timeZone = zone;
    w.days = List.of(days);
    return w;
  }

  // 2027-02-16 is a Tuesday.
  static final Instant TUE_10_UTC = Instant.parse("2027-02-16T10:00:00Z");

  @Test
  void noWindowsMeansAlwaysOpen() {
    assertThat(ChangeWindows.open(List.of(), TUE_10_UTC)).isTrue();
    assertThat(ChangeWindows.open(null, TUE_10_UTC)).isTrue();
    assertThat(ChangeWindows.nextOpening(List.of(), TUE_10_UTC)).isEmpty();
  }

  @Test
  void openOnItsDaysBetweenStartAndEnd() {
    var w = List.of(window("09:00", "16:00", "UTC", "Tue", "Wed", "Thu"));
    assertThat(ChangeWindows.open(w, TUE_10_UTC)).isTrue();
    assertThat(ChangeWindows.open(w, Instant.parse("2027-02-16T16:00:00Z"))).isFalse();
    assertThat(ChangeWindows.open(w, Instant.parse("2027-02-15T10:00:00Z"))).as("Monday").isFalse();
  }

  @Test
  void timeZonesApply() {
    // 10:00 UTC is 11:00 in Amsterdam in winter.
    var w = List.of(window("11:00", "12:00", "Europe/Amsterdam"));
    assertThat(ChangeWindows.open(w, TUE_10_UTC)).isTrue();
    assertThat(ChangeWindows.open(w, Instant.parse("2027-02-16T11:30:00Z"))).isFalse();
  }

  @Test
  void windowsOverMidnightBelongToTheDayTheyOpen() {
    var w = List.of(window("22:00", "02:00", "UTC", "Fri"));
    assertThat(ChangeWindows.open(w, Instant.parse("2027-02-19T23:00:00Z")))
        .as("Fri 23:00")
        .isTrue();
    assertThat(ChangeWindows.open(w, Instant.parse("2027-02-20T01:00:00Z")))
        .as("Sat 01:00")
        .isTrue();
    assertThat(ChangeWindows.open(w, Instant.parse("2027-02-21T01:00:00Z")))
        .as("Sun 01:00")
        .isFalse();
  }

  @Test
  void nextOpeningAndRecheck() {
    var w = List.of(window("09:00", "16:00", "UTC", "Thu"));
    assertThat(ChangeWindows.nextOpening(w, TUE_10_UTC))
        .contains(Instant.parse("2027-02-18T09:00:00Z"));
    assertThat(ChangeWindows.recheck(w, TUE_10_UTC)).isEqualTo(Duration.ofHours(1));
    assertThat(ChangeWindows.recheck(w, Instant.parse("2027-02-18T08:50:00Z")))
        .isEqualTo(Duration.ofMinutes(10).plusSeconds(5));
    assertThat(ChangeWindows.describe(w)).isEqualTo("Thu 09:00-16:00 UTC");
  }
}
