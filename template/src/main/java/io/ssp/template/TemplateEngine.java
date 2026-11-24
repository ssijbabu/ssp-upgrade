package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cel.bundle.Cel;
import dev.cel.common.CelAbstractSyntaxTree;
import dev.cel.common.CelValidationException;
import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.CelRuntime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Renders a JSON tree whose strings may hold {@code ${...}} CEL expressions (OpenChoreo's syntax).
 *
 * <ul>
 *   <li>A string that is exactly one expression keeps the result's type ({@code ${replicas}} is a
 *       number); otherwise every expression is interpolated as text (objects as JSON).
 *   <li>Map keys may be expressions; they must evaluate to strings.
 *   <li>A value or list item that evaluates to {@code oc_omit()} is dropped.
 * </ul>
 *
 * Compiled expressions are cached; the engine is thread-safe, a {@link Budget} is not.
 */
public final class TemplateEngine {

  private final Map<String, CelRuntime.Program> programs = new ConcurrentHashMap<>();

  /** Renders {@code template} with {@code variables} (JSON values by top-level name). */
  public JsonNode render(JsonNode template, Map<String, JsonNode> variables, Budget budget) {
    Map<String, Object> vars = celVars(variables);
    Object out = walk(template, vars, budget);
    return out == OMITTED ? Values.JSON.nullNode() : (JsonNode) out;
  }

  /** Evaluates one expression (without {@code ${}}) and returns its value as JSON. */
  public JsonNode evaluate(String expression, Map<String, JsonNode> variables, Budget budget) {
    return Values.toJson(eval(expression, celVars(variables), budget));
  }

  /**
   * Evaluates a condition written as {@code ${...}} (or a bare expression) and requires a boolean.
   */
  public boolean condition(String expression, Map<String, JsonNode> variables, Budget budget) {
    Object v = eval(strip(expression), celVars(variables), budget);
    if (v instanceof Boolean b) {
      return b;
    }
    throw new TemplateException(
        "${"
            + TemplateException.fragment(strip(expression))
            + "} must be true or false, got "
            + Values.interpolate(v));
  }

  /** {@code ${x}} to {@code x}; a string without the marker is returned unchanged. */
  public static String strip(String expression) {
    String t = expression.trim();
    List<ExpressionScanner.Span> spans = ExpressionScanner.find(t);
    if (spans.size() == 1
        && spans.getFirst().start() == 0
        && spans.getFirst().end() == t.length()) {
      return spans.getFirst().inner();
    }
    return t;
  }

  static Map<String, Object> celVars(Map<String, JsonNode> variables) {
    Map<String, Object> vars = new TreeMap<>();
    variables.forEach((k, v) -> vars.put(k, Values.toCel(v)));
    return vars;
  }

  private static final Object OMITTED = new Object();

  private Object walk(JsonNode node, Map<String, Object> vars, Budget budget) {
    if (node.isTextual()) {
      return renderString(node.asText(), vars, budget);
    }
    if (node.isObject()) {
      ObjectNode out = Values.JSON.objectNode();
      // Sorted, so the first failing expression (named in errors) is the same every time.
      java.util.SortedSet<String> keys = new java.util.TreeSet<>();
      node.fieldNames().forEachRemaining(keys::add);
      for (String key : keys) {
        Object k = renderString(key, vars, budget);
        if (k == OMITTED) {
          continue;
        }
        JsonNode kj = (JsonNode) k;
        if (!kj.isTextual()) {
          throw new TemplateException(
              "map key "
                  + TemplateException.fragment(key)
                  + " must evaluate to a string, got "
                  + kj);
        }
        Object v = walk(node.get(key), vars, budget);
        if (v != OMITTED) {
          out.set(kj.asText(), (JsonNode) v);
        }
      }
      return out;
    }
    if (node.isArray()) {
      ArrayNode out = Values.JSON.arrayNode();
      for (JsonNode item : node) {
        Object v = walk(item, vars, budget);
        if (v != OMITTED) {
          out.add((JsonNode) v);
        }
      }
      return out;
    }
    return node;
  }

  private Object renderString(String s, Map<String, Object> vars, Budget budget) {
    List<ExpressionScanner.Span> spans = ExpressionScanner.find(s);
    if (spans.isEmpty()) {
      return Values.JSON.textNode(s);
    }
    String trimmed = s.trim();
    if (spans.size() == 1
        && s.substring(spans.getFirst().start(), spans.getFirst().end()).equals(trimmed)) {
      Object v = eval(spans.getFirst().inner(), vars, budget);
      return CustomFunctions.OMIT.equals(v) ? OMITTED : withoutOmitted(Values.toJson(v));
    }
    StringBuilder b = new StringBuilder(s.length());
    int cursor = 0;
    for (ExpressionScanner.Span span : spans) {
      Object v = eval(span.inner(), vars, budget);
      if (CustomFunctions.OMIT.equals(v)) {
        throw new TemplateException(
            "oc_omit() can only be the whole value, not part of " + TemplateException.fragment(s));
      }
      b.append(s, cursor, span.start()).append(Values.interpolate(v));
      cursor = span.end();
    }
    b.append(s, cursor, s.length());
    return Values.JSON.textNode(b.toString());
  }

  /** Removes oc_omit() values nested in a computed map or list. */
  private static JsonNode withoutOmitted(JsonNode n) {
    if (n instanceof ObjectNode o) {
      List<String> drop = new java.util.ArrayList<>();
      o.properties()
          .forEach(e -> {
            if (e.getValue().isTextual() && CustomFunctions.OMIT.equals(e.getValue().asText())) {
              drop.add(e.getKey());
            } else {
              withoutOmitted(e.getValue());
            }
          });
      o.remove(drop);
    } else if (n instanceof ArrayNode a) {
      for (int i = a.size() - 1; i >= 0; i--) {
        if (a.get(i).isTextual() && CustomFunctions.OMIT.equals(a.get(i).asText())) {
          a.remove(i);
        } else {
          withoutOmitted(a.get(i));
        }
      }
    }
    return n;
  }

  Object eval(String expression, Map<String, Object> vars, Budget budget) {
    budget.checkBefore(expression);
    CelRuntime.Program program = program(expression, vars);
    long[] used = {0};
    try {
      Object v =
          program.trace(
              vars,
              (expr, result) -> {
                used[0]++;
                budget.charge(expression, used[0]);
              });
      return v instanceof Optional<?> o && o.isEmpty() ? null : v;
    } catch (CelEvaluationException e) {
      Budget.LimitExceeded limit = cause(e, Budget.LimitExceeded.class);
      if (limit != null) {
        throw new TemplateException(limit.getMessage());
      }
      throw new TemplateException(
          "${" + TemplateException.fragment(expression) + "}: " + clean(e.getMessage()), e);
    } catch (Budget.LimitExceeded e) {
      throw new TemplateException(e.getMessage());
    }
  }

  private CelRuntime.Program program(String expression, Map<String, Object> vars) {
    String key = String.join(",", vars.keySet()) + "\n" + expression;
    return programs.computeIfAbsent(
        key,
        k -> {
          Cel cel = CelSetup.forVariables(vars.keySet());
          try {
            CelAbstractSyntaxTree ast = cel.compile(expression).getAst();
            return cel.createProgram(ast);
          } catch (CelValidationException e) {
            throw new TemplateException(
                "${" + TemplateException.fragment(expression) + "}: " + clean(e.getMessage()), e);
          } catch (CelEvaluationException e) {
            throw new TemplateException(
                "${" + TemplateException.fragment(expression) + "}: " + clean(e.getMessage()), e);
          }
        });
  }

  private static String clean(String message) {
    if (message == null) {
      return "evaluation failed";
    }
    // cel-java repeats the expression with a caret under it; the first line is enough.
    String first = message.lines().findFirst().orElse(message);
    return first
        .replaceFirst("^(ERROR|evaluation error)[^:]*: ", "")
        .replaceFirst("^<input>:\\d+:\\d+: ", "");
  }

  private static <T extends Throwable> T cause(Throwable t, Class<T> type) {
    for (Throwable c = t; c != null; c = c.getCause()) {
      if (type.isInstance(c)) {
        return type.cast(c);
      }
    }
    return null;
  }
}
