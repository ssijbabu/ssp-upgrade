package io.ssp.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.api.model.authentication.TokenRequestBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.http.HttpRequest;
import io.fabric8.kubernetes.client.http.HttpResponse;
import jakarta.inject.Inject;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code kubectl ssp logs} and {@code kubectl ssp metrics} (plan week 22): a component's logs and
 * usage across every cluster it runs on, through SSP's observer API on the hub. The API checks your
 * token against the hub's RBAC: you see the applications you may read.
 */
public final class ObserverCommands {

  private ObserverCommands() {}

  static final String PROXY =
      "/api/v1/namespaces/ssp-system/services/http:ssp-controllers:http/proxy";

  /** Shared options: which component, and how to authenticate. */
  abstract static class Base implements Callable<Integer> {
    @Inject KubernetesClient client;

    @Parameters(index = "0", description = "Component name.")
    String component;

    @Option(names = "--app", required = true, description = "Application.")
    String application;

    @Option(
        names = {"-e", "--env"},
        description = "Environment (default: all).")
    String environment;

    @Option(
        names = "--as-service-account",
        description =
            "namespace/name: use a short-lived token for this service account (for logins without a token, such as the local kind admin).")
    String serviceAccount;

    String token() {
      if (serviceAccount != null) {
        String[] p = serviceAccount.split("/", 2);
        return client
            .serviceAccounts()
            .inNamespace(p[0])
            .withName(p[1])
            .tokenRequest(
                new TokenRequestBuilder()
                    .withNewSpec()
                    .withExpirationSeconds(600L)
                    .endSpec()
                    .build())
            .getStatus()
            .getToken();
      }
      String t = client.getConfiguration().getAutoOAuthToken();
      if (t == null || t.isBlank()) {
        t = client.getConfiguration().getOauthToken();
      }
      if (t == null || t.isBlank()) {
        throw new IllegalStateException(
            "your kubeconfig has no token (certificate login); sign in with Entra ID, or use --as-service-account");
      }
      return t;
    }

    JsonNode get(String path) throws Exception {
      HttpRequest req =
          client
              .getHttpClient()
              .newHttpRequestBuilder()
              .uri(client.getConfiguration().getMasterUrl().replaceAll("/$", "") + PROXY + path)
              .header("X-SSP-Token", token())
              .build();
      HttpResponse<String> res =
          client.getHttpClient().sendAsync(req, String.class).get(60, TimeUnit.SECONDS);
      if (res.code() / 100 != 2) {
        throw new IllegalStateException("observer: " + res.code() + " " + res.body());
      }
      return new ObjectMapper().readTree(res.body());
    }

    String base() {
      return "/observer/v1/applications/" + application + "/components/" + component;
    }

    String envQuery(String sep) {
      return environment == null
          ? ""
          : sep + "environment=" + URLEncoder.encode(environment, StandardCharsets.UTF_8);
    }
  }

  @Command(name = "logs", description = "A component's logs from every cluster it runs on.")
  public static class Logs extends Base {
    @Option(
        names = "--since",
        defaultValue = "1h",
        description = "How far back, for example 30m, 2h, 1d (default 1h).")
    String since;

    @Option(
        names = "--tail",
        defaultValue = "200",
        description = "At most this many lines (default 200).")
    int tail;

    @Override
    public Integer call() throws Exception {
      JsonNode lines = get(base() + "/logs?since=" + since + "&limit=" + tail + envQuery("&"));
      List<JsonNode> list = new ArrayList<>();
      lines.forEach(list::add);
      java.util.Collections.reverse(list);
      for (JsonNode l : list) {
        System.out.println(
            l.path("time").asText()
                + " "
                + l.path("cluster").asText()
                + "/"
                + l.path("pod").asText()
                + " "
                + l.path("line").asText());
      }
      return 0;
    }
  }

  @Command(name = "metrics", description = "A component's CPU and memory per cluster.")
  public static class Metrics extends Base {
    @Override
    public Integer call() throws Exception {
      JsonNode usage = get(base() + "/metrics" + envQuery("?"));
      List<List<String>> rows = new ArrayList<>();
      for (JsonNode u : usage) {
        rows.add(
            List.of(
                u.path("cluster").asText(),
                u.path("cpu").isNull() ? "" : String.format("%.3f", u.path("cpu").asDouble()),
                u.path("memoryBytes").isNull()
                    ? ""
                    : (u.path("memoryBytes").asLong() / (1024 * 1024)) + " MiB"));
      }
      System.out.print(Table.render(List.of("CLUSTER", "CPU (cores)", "MEMORY"), rows));
      return 0;
    }
  }
}
