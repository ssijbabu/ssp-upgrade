package io.ssp.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TemplateEngineTest {

  private final TemplateEngine engine = new TemplateEngine();

  private JsonNode render(String template, String vars) {
    return render(template, vars, Budget.defaults());
  }

  private JsonNode render(String template, String vars, Budget budget) {
    Map<String, JsonNode> m = new java.util.TreeMap<>();
    Yaml.read(vars).properties().forEach(e -> m.put(e.getKey(), e.getValue()));
    return engine.render(Yaml.read(template), m, budget);
  }

  @Test
  void aConstantTemplateRendersUnchanged() {
    String t =
        "apiVersion: v1\nkind: ConfigMap\nmetadata: {name: x}\ndata: {a: '1', b: [1, 2, {c: true}]}";
    assertThat(Yaml.canonical(render(t, "{}"))).isEqualTo(Yaml.canonical(Yaml.read(t)));
  }

  @Test
  void aWholeExpressionKeepsItsTypeAndMixedTextIsInterpolated() {
    JsonNode out =
        render("n: ${p.n}\ns: 'n=${p.n}, m=${p.m}'\nb: ${p.n > 1}", "p: {n: 2, m: {k: v}}");
    assertThat(out.get("n").isNumber()).isTrue();
    assertThat(out.get("s").asText()).isEqualTo("n=2, m={\"k\":\"v\"}");
    assertThat(out.get("b").asBoolean()).isTrue();
  }

  @Test
  void omitDropsFieldsAndListItemsButNotPartOfAString() {
    JsonNode out = render("a: ${oc_omit()}\nb: [1, '${oc_omit()}', 3]\nc: keep", "{}");
    assertThat(out.has("a")).isFalse();
    assertThat(out.get("b")).hasSize(2);
    assertThatThrownBy(() -> render("a: 'x-${oc_omit()}'", "{}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("oc_omit() can only be the whole value");
  }

  @Test
  void dynamicMapKeysMustBeStrings() {
    assertThat(render("'${p.k}': v", "p: {k: name}").get("name").asText()).isEqualTo("v");
    assertThatThrownBy(() -> render("'${p.n}': v", "p: {n: 1}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("must evaluate to a string");
  }

  @Test
  void errorsNameTheExpression() {
    assertThatThrownBy(() -> render("a: ${nope.x}", "{}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("${nope.x}")
        .hasMessageContaining("undeclared reference to 'nope'");
    assertThatThrownBy(() -> render("a: ${p.missing}", "p: {}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("${p.missing}");
    assertThatThrownBy(() -> render("a: ${unknown_fn(1)}", "{}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("unknown_fn");
  }

  @Test
  void nestedAndUnclosedMarkersAreErrors() {
    assertThatThrownBy(() -> render("a: '${x ${y}}'", "{}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("nested ${");
    assertThatThrownBy(() -> render("a: '${x'", "{}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("unclosed ${");
  }

  @Test
  void aBigLoopIsStoppedByTheIterationCap() {
    assertThatThrownBy(() -> render("a: ${lists.range(20000).map(i, i)}", "{}"))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("budget");
  }

  @Test
  void thePerExpressionLimitStopsAnExpensiveExpression() {
    Budget small = new Budget(500, 1_000_000, Duration.ofSeconds(5), Clock.systemUTC());
    assertThatThrownBy(() -> render("a: ${lists.range(300).map(i, i * 2)}", "{}", small))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("exceeds the per-expression cost limit of 500");
  }

  @Test
  void theTotalBudgetIsSharedByEveryExpression() {
    Budget b = new Budget(1_000, 50, Duration.ofSeconds(5), Clock.systemUTC());
    StringBuilder t = new StringBuilder();
    for (int i = 0; i < 40; i++) {
      t.append("k").append(i).append(": ${p.a + p.a + p.a}\n");
    }
    assertThatThrownBy(() -> render(t.toString(), "p: {a: 1}", b))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("render cost budget of 50 exceeded");
  }

  @Test
  void anExpiredDeadlineStopsTheRender() {
    Clock past = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    Budget b = new Budget(1_000, 1_000, Duration.ofSeconds(-1), past);
    assertThatThrownBy(() -> render("a: ${1 + 1}", "{}", b))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("timed out");
  }

  @Test
  void errorMessagesAreTheSameOnEveryRun() {
    String t = "z: ${p.z}\na: ${p.a.missing}\nm: ${p.m.missing}";
    String first = null;
    for (int i = 0; i < 5; i++) {
      try {
        render(t, "p: {a: {}, m: {}, z: 1}");
      } catch (TemplateException e) {
        if (first == null) {
          first = e.getMessage();
        }
        assertThat(e.getMessage()).isEqualTo(first);
      }
    }
    assertThat(first).contains("${p.a.missing}");
  }

  @Test
  void conditionMustBeBoolean() {
    assertThat(engine.condition("${1 < 2}", Map.of(), Budget.defaults())).isTrue();
    assertThatThrownBy(() -> engine.condition("${'yes'}", Map.of(), Budget.defaults()))
        .isInstanceOf(TemplateException.class)
        .hasMessageContaining("must be true or false");
  }
}
