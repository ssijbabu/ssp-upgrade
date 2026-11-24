package io.ssp.template;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class SchemasTest {

  private static final JsonNode SCHEMA =
      Yaml.read(
          """
          type: object
          $defs:
            Quantity: {type: object, default: {}, properties: {cpu: {type: string, default: 100m}}}
          required: [port]
          properties:
            port: {type: integer, minimum: 1, maximum: 65535}
            replicas: {type: integer, default: 1, minimum: 0}
            mode: {type: string, enum: [a, b], default: a}
            resources: {$ref: '#/$defs/Quantity'}
            tags: {type: array, items: {type: string, pattern: '^[a-z]+$'}, maxItems: 2}
            nested: {type: object, properties: {x: {type: integer, default: 5}}}
          """);

  @Test
  void fillsDefaultsLikeKubernetes() {
    JsonNode v = Schemas.withDefaults(SCHEMA, Yaml.read("port: 80"));
    assertThat(v.get("replicas").asInt()).isEqualTo(1);
    assertThat(v.get("mode").asText()).isEqualTo("a");
    assertThat(v.at("/resources/cpu").asText()).isEqualTo("100m");
    // No default for the parent: nested defaults do not apply.
    assertThat(v.has("nested")).isFalse();
    assertThat(Schemas.withDefaults(SCHEMA, Yaml.read("nested: {}")).at("/nested/x").asInt())
        .isEqualTo(5);
  }

  @Test
  void reportsEveryProblemWithItsPath() {
    assertThat(Schemas.validate(SCHEMA, Yaml.read("port: 80"))).isEmpty();
    assertThat(
            Schemas.validate(
                SCHEMA,
                Yaml.read(
                    "{replicas: -1, mode: c, tags: [ok, Bad, x], extra: 1, resources: {cpu: 1}}")))
        .containsExactlyInAnyOrder(
            "port: is required",
            "replicas: must be at least 0",
            "mode: must be one of [\"a\",\"b\"]",
            "tags: must have at most 2 items",
            "tags[1]: must match ^[a-z]+$",
            "extra: unknown field",
            "resources.cpu: must be a string, got 1");
  }

  @Test
  void noSchemaAcceptsAnything() {
    assertThat(Schemas.validate(null, Yaml.read("a: 1"))).isEmpty();
    assertThat(Schemas.withDefaults(null, null).isObject()).isTrue();
  }
}
