package io.ssp.core.hooks;

import com.fasterxml.jackson.databind.JsonNode;
import io.ssp.template.Budget;
import io.ssp.template.TemplateEngine;
import io.ssp.template.TemplateException;
import java.util.Map;

/**
 * Evaluates the CEL {@code when} of hooks and readiness gates over {@code binding}, {@code release},
 * {@code component}, {@code workload} and {@code environment} (JSON). Empty means always. An
 * expression that fails to evaluate counts as true: the module decides, not a typo in a filter.
 */
public final class When {
  private static final TemplateEngine ENGINE = new TemplateEngine();

  private When() {}

  public static boolean holds(String when, Map<String, JsonNode> vars) {
    if (when == null || when.isBlank()) {
      return true;
    }
    String expr = when.trim().startsWith("${") ? when.trim() : "${" + when.trim() + "}";
    try {
      return ENGINE.condition(expr, vars, Budget.defaults());
    } catch (TemplateException e) {
      return true;
    }
  }
}
