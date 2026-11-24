package io.ssp.controllers.release;

import io.ssp.api.v1alpha1.EnvironmentSpec.ChangeWindow;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Production change windows (plan week 12, OP-2): when a binding may move to a new release. A
 * window opens on its days at {@code start} and closes at {@code end} (the next day when {@code
 * end} is before {@code start}), in its time zone.
 */
public final class ChangeWindows {

  private static final List<String> DAYS = List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");

  private ChangeWindows() {}

  /** True when there are no windows, or one of them is open at {@code now}. */
  public static boolean open(List<ChangeWindow> windows, Instant now) {
    if (windows == null || windows.isEmpty()) {
      return true;
    }
    return windows.stream().anyMatch(w -> openNow(w, now));
  }

  /** When the next window opens after {@code now}; empty when there are no windows. */
  public static Optional<Instant> nextOpening(List<ChangeWindow> windows, Instant now) {
    if (windows == null || windows.isEmpty()) {
      return Optional.empty();
    }
    Instant best = null;
    for (ChangeWindow w : windows) {
      ZoneId zone = zone(w);
      LocalDate day = now.atZone(zone).toLocalDate();
      for (int i = 0; i <= 7; i++) {
        LocalDate d = day.plusDays(i);
        if (!onDay(w, d.getDayOfWeek())) {
          continue;
        }
        Instant opens = d.atTime(LocalTime.parse(w.start)).atZone(zone).toInstant();
        if (opens.isAfter(now)) {
          if (best == null || opens.isBefore(best)) {
            best = opens;
          }
          break;
        }
      }
    }
    return Optional.ofNullable(best);
  }

  /** How long to wait before checking again: until the next opening, at most an hour. */
  public static Duration recheck(List<ChangeWindow> windows, Instant now) {
    Duration max = Duration.ofHours(1);
    return nextOpening(windows, now)
        .map(t -> Duration.between(now, t).plusSeconds(5))
        .filter(d -> d.compareTo(max) < 0)
        .orElse(max);
  }

  /** A readable summary, for status messages: "Tue-Thu 09:00-16:00 Europe/Amsterdam". */
  public static String describe(List<ChangeWindow> windows) {
    return String.join(
        ", ",
        windows.stream()
            .map(w ->
                (w.days == null || w.days.isEmpty() ? "daily" : String.join("/", w.days))
                    + " "
                    + w.start
                    + "-"
                    + w.end
                    + " "
                    + zone(w))
            .toList());
  }

  private static boolean openNow(ChangeWindow w, Instant now) {
    ZoneId zone = zone(w);
    ZonedDateTime t = now.atZone(zone);
    LocalTime start = LocalTime.parse(w.start);
    LocalTime end = LocalTime.parse(w.end);
    LocalTime time = t.toLocalTime();
    if (!end.isBefore(start)) {
      return onDay(w, t.getDayOfWeek()) && !time.isBefore(start) && time.isBefore(end);
    }
    // Over midnight: open from start on a window day until end the next day.
    if (!time.isBefore(start)) {
      return onDay(w, t.getDayOfWeek());
    }
    return time.isBefore(end) && onDay(w, t.getDayOfWeek().minus(1));
  }

  private static boolean onDay(ChangeWindow w, DayOfWeek day) {
    return w.days == null || w.days.isEmpty() || w.days.contains(DAYS.get(day.getValue() - 1));
  }

  private static ZoneId zone(ChangeWindow w) {
    return w.timeZone == null || w.timeZone.isBlank() ? ZoneId.of("UTC") : ZoneId.of(w.timeZone);
  }
}
