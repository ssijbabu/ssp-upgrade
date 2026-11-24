package io.ssp.template;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Limits for one unit of work (one reconcile or one {@code kubectl ssp render}): CEL nodes
 * evaluated per expression and in total, and a deadline. cel-java reports no evaluation cost
 * (ADR-007), so cost is the number of evaluated expression nodes, counted by an evaluation
 * listener; loops are also capped by {@link CelSetup#MAX_ITERATIONS}.
 *
 * <p>Not thread-safe: a render is sequential.
 */
public final class Budget {

  /** Defaults: generous for real templates, small enough to stop a hostile one quickly. */
  public static final long DEFAULT_PER_EXPRESSION = 100_000;

  public static final long DEFAULT_TOTAL = 1_000_000;

  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

  private final long perExpression;
  private final long total;
  private final Instant deadline;
  private final Clock clock;
  private long spent;

  public Budget(long perExpression, long total, Duration timeout, Clock clock) {
    this.perExpression = perExpression;
    this.total = total;
    this.clock = clock;
    this.deadline = clock.instant().plus(timeout);
  }

  public static Budget defaults() {
    return new Budget(DEFAULT_PER_EXPRESSION, DEFAULT_TOTAL, DEFAULT_TIMEOUT, Clock.systemUTC());
  }

  /** The nodes evaluated so far. */
  public long spent() {
    return spent;
  }

  /** Before an evaluation: refuse when nothing is left. */
  void checkBefore(String expression) {
    if (spent >= total) {
      throw new TemplateException(
          "render cost budget of "
              + total
              + " exceeded before ${"
              + TemplateException.fragment(expression)
              + "}");
    }
    if (clock.instant().isAfter(deadline)) {
      throw new TemplateException(
          "render timed out before ${" + TemplateException.fragment(expression) + "}");
    }
  }

  /** Called for every evaluated node of one expression; {@code used} counts that expression. */
  void charge(String expression, long used) {
    spent++;
    if (used > perExpression) {
      throw new LimitExceeded(
          "expression ${"
              + TemplateException.fragment(expression)
              + "} exceeds the per-expression cost limit of "
              + perExpression);
    }
    if (spent > total) {
      throw new LimitExceeded(
          "render cost budget of "
              + total
              + " exceeded in ${"
              + TemplateException.fragment(expression)
              + "}");
    }
    if ((used & 0xFF) == 0) {
      checkDeadline(expression);
    }
  }

  void checkDeadline(String expression) {
    if (clock.instant().isAfter(deadline)) {
      throw new LimitExceeded(
          "render timed out in ${" + TemplateException.fragment(expression) + "}");
    }
  }

  /** Thrown from inside an evaluation; becomes a {@link TemplateException}. */
  static final class LimitExceeded extends RuntimeException {
    LimitExceeded(String message) {
      super(message, null, false, false);
    }
  }
}
