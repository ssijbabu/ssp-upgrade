package io.ssp.core.conversion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.util.List;
import org.junit.jupiter.api.Test;

class LegacyShapeTest {

  static ObjectNode yaml(String s) {
    return Serialization.unmarshal(s, ObjectNode.class);
  }

  static final List<String> V1BETA1 =
      List.of(
          """
          apiVersion: ssp.io/v1beta1
          kind: Component
          metadata: {name: api, namespace: app-shop}
          spec:
            type: web-service
            autoRelease: true
            build: {template: dockerfile, path: services/api}
          status:
            latestRelease: api-1
            lastBuiltRevision: abc1234
            latestBuild: api-abc1234
          """,
          """
          apiVersion: ssp.io/v1beta1
          kind: Workload
          metadata: {name: api, namespace: app-shop}
          spec:
            component: api
            container: {image: nginx}
            endpoints: {http: {type: HTTP, port: 8080}}
            dependencies: [{component: orders, endpoint: http}]
            uses: [{resource: db}]
          """,
          """
          apiVersion: ssp.io/v1beta1
          kind: ReleaseBinding
          metadata: {name: api-dv, namespace: app-shop}
          spec:
            component: api
            environment: dv
            line: v2
            traffic: {canaryRelease: api-2, canaryWeight: 10}
          status:
            release: api-1
            endpoints: [{name: http, visibility: project, url: "http://api"}]
            rebuild: {phase: Succeeded, image: "x@sha256:1"}
          """,
          """
          apiVersion: ssp.io/v1beta1
          kind: Environment
          metadata: {name: pr}
          spec:
            stack: pr
            production: true
            rebuild: true
            gateway: {name: gw, namespace: gw, host: pr.example}
            alerting: {rules: true, incidents: true}
          """);

  @Test
  void moduleFieldsMoveIntoSections() {
    ObjectNode c = LegacyShape.up(yaml(V1BETA1.get(0)));
    assertThat(c.at("/spec/extensions/build/template").asText()).isEqualTo("dockerfile");
    assertThat(c.at("/spec/build").isMissingNode()).isTrue();
    assertThat(c.at("/spec/autoRelease").asBoolean()).as("core field stays").isTrue();
    assertThat(c.at("/status/extensions/build/lastBuiltRevision").asText()).isEqualTo("abc1234");

    ObjectNode w = LegacyShape.up(yaml(V1BETA1.get(1)));
    assertThat(w.at("/spec/extensions/networking/dependencies/0/component").asText())
        .isEqualTo("orders");
    assertThat(w.at("/spec/extensions/resources/uses/0/resource").asText()).isEqualTo("db");
    assertThat(w.at("/spec/endpoints/http/port").asInt())
        .as("declarations stay in core")
        .isEqualTo(8080);

    ObjectNode b = LegacyShape.up(yaml(V1BETA1.get(2)));
    assertThat(b.at("/spec/extensions/production-stack/line").asText()).isEqualTo("v2");
    assertThat(b.at("/spec/extensions/progressive-delivery/traffic/canaryWeight").asInt())
        .isEqualTo(10);
    assertThat(b.at("/status/extensions/networking/endpoints/0/url").asText())
        .isEqualTo("http://api");
    assertThat(b.at("/status/extensions/supply-chain/rebuild/phase").asText())
        .isEqualTo("Succeeded");
  }

  @Test
  void environmentFieldsThatBecamePoliciesAreKeptInTheStash() {
    ObjectNode e = LegacyShape.up(yaml(V1BETA1.get(3)));
    assertThat(e.at("/spec/gateway").isMissingNode()).isTrue();
    assertThat(e.at("/spec/production").asBoolean()).isTrue();
    assertThat(e.at("/metadata/annotations").path(LegacyShape.STASH).asText())
        .contains("pr.example")
        .contains("incidents")
        .contains("rebuild");
  }

  @Test
  void everyObjectSurvivesARoundTrip() {
    for (String doc : V1BETA1) {
      ObjectNode before = yaml(doc);
      ObjectNode back = LegacyShape.down(LegacyShape.up(before));
      back.withObject("/metadata").remove("annotations");
      if (back.path("metadata").isEmpty()) {
        back.remove("metadata");
      }
      ObjectNode expected = before.deepCopy();
      assertThat(back).as(before.path("kind").asText()).isEqualTo(expected);
    }
  }

  @Test
  void sectionsOfOtherModulesSurviveTheStoredVersion() {
    // v1beta2 write, stored as v1beta1, read as v1beta2: nothing lost, including a third-party
    // module's spec section and another module's status section (a status write cannot carry an
    // annotation, so they stay in place).
    ObjectNode v2 =
        yaml(
            """
            apiVersion: ssp.io/v1beta2
            kind: ReleaseBinding
            metadata: {name: web-dv, namespace: app-shop}
            spec:
              environment: dv
              readinessGates: [{conditionType: networking.ssp.io/DependenciesResolved}]
              extensions:
                autoscaling: {mode: keda}
                production-stack: {line: v2}
            status:
              extensions:
                progressive-delivery: {step: 2}
                networking: {endpoints: [{name: site, url: "http://x"}]}
            """);
    ObjectNode stored = LegacyShape.down(v2);
    assertThat(stored.at("/spec/line").asText()).isEqualTo("v2");
    assertThat(stored.at("/status/endpoints/0/url").asText()).isEqualTo("http://x");
    assertThat(stored.at("/status/extensions/progressive-delivery/step").asInt()).isEqualTo(2);
    assertThat(stored.at("/spec/extensions/autoscaling/mode").asText()).isEqualTo("keda");
    assertThat(stored.at("/metadata/annotations").has(LegacyShape.STASH)).isFalse();
    ObjectNode read = LegacyShape.up(stored);
    assertThat(read.at("/spec/extensions/autoscaling/mode").asText()).isEqualTo("keda");
    assertThat(read.at("/spec/extensions/production-stack/line").asText()).isEqualTo("v2");
    assertThat(read.at("/spec/readinessGates/0/conditionType").asText())
        .isEqualTo("networking.ssp.io/DependenciesResolved");
    assertThat(read.at("/status/extensions/progressive-delivery/step").asInt()).isEqualTo(2);
    assertThat(read.at("/status/extensions/networking/endpoints/0/url").asText())
        .isEqualTo("http://x");
  }

  @Test
  void sectionsAnEarlierVersionStashedAreGivenBack() {
    ObjectNode stored =
        yaml(
            """
            apiVersion: ssp.io/v1beta1
            kind: Workload
            metadata:
              name: web
              annotations:
                ssp.io/v1beta1-fields: '{"extensions":{"autoscaling":{"min":2}}}'
            spec: {containers: {}}
            """);
    ObjectNode read = LegacyShape.up(stored);
    assertThat(read.at("/spec/extensions/autoscaling/min").asInt()).isEqualTo(2);
    assertThat(read.at("/metadata/annotations").has(LegacyShape.STASH)).isFalse();
  }

  @Test
  void theConversionWebhookAnswersAReview() throws Exception {
    String review =
        """
        {"apiVersion":"apiextensions.k8s.io/v1","kind":"ConversionReview",
         "request":{"uid":"u1","desiredAPIVersion":"ssp.io/v1beta2",
           "objects":[{"apiVersion":"ssp.io/v1alpha1","kind":"Component","metadata":{"name":"a"},
                       "spec":{"type":"t","build":{"template":"dockerfile"}}}]}}
        """;
    var out = Serialization.jsonMapper().readTree(new ConversionResource().convert(review));
    assertThat(out.at("/response/uid").asText()).isEqualTo("u1");
    assertThat(out.at("/response/result/status").asText()).isEqualTo("Success");
    assertThat(out.at("/response/convertedObjects/0/apiVersion").asText())
        .isEqualTo("ssp.io/v1beta2");
    assertThat(out.at("/response/convertedObjects/0/spec/extensions/build/template").asText())
        .isEqualTo("dockerfile");
  }

  @Test
  void releaseNamesStayTheSameAcrossVersions() {
    ObjectNode old =
        yaml(
            """
            component: api
            endpointTypes: [{name: http, spec: {}}]
            build: {template: dockerfile}
            workload: {container: {image: nginx}, dependencies: [{component: o, endpoint: h}]}
            """);
    ObjectNode newer =
        yaml(
            """
            component: api
            workload: {container: {image: nginx}, extensions: {networking: {dependencies: [{component: o, endpoint: h}]}}}
            extensions: {networking: {endpointTypes: [{name: http, spec: {}}]}, build: {template: dockerfile}}
            """);
    ObjectNode legacy = old.deepCopy();
    legacy.remove("build");
    assertThat(LegacyShape.releaseSpecForHash(newer)).isEqualTo(legacy);
  }
}
