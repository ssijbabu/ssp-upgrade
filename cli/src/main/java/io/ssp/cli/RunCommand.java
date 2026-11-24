package io.ssp.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.http.HttpRequest;
import io.fabric8.kubernetes.client.http.HttpResponse;
import jakarta.inject.Inject;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code kubectl ssp run <command> [args] [--flag value]}: commands of the enabled modules
 * (ADR-014), read from their {@code commands.yaml} on the hub, so the CLI needs no new release when
 * a module adds commands. {@code kubectl ssp run} alone lists them. Requests go through the hub's
 * service proxy to the module's API with your hub token ({@code X-SSP-Token}); the module checks
 * access.
 */
@Command(
    name = "run",
    description = "Commands of the enabled modules (kubectl ssp run lists them).")
public class RunCommand implements Callable<Integer> {
  static final ObjectMapper JSON = new ObjectMapper();
  static final YAMLMapper YAML = new YAMLMapper();

  @Inject KubernetesClient client;

  @Parameters(arity = "0..*", description = "The command words, then its arguments.")
  List<String> words = new ArrayList<>();

  @Option(names = "--app", description = "Application (for commands that need one).")
  String application;

  @Option(names = "--set", description = "A flag of the module command: name=value (repeatable).")
  Map<String, String> flags = new LinkedHashMap<>();

  @Option(
      names = {"-o", "--output"},
      description = "table (default), json or yaml.")
  String output = "table";

  /** One command of a module, with where its API is. */
  record ModuleCommand(
      String module, JsonNode spec, String service, int port, String namespace, String basePath) {
    String name() {
      return spec.path("name").asText();
    }
  }

  List<ModuleCommand> commands() throws Exception {
    List<ModuleCommand> out = new ArrayList<>();
    for (ConfigMap cm :
        client
            .configMaps()
            .inNamespace("ssp-system")
            .withLabel("ssp.io/experience", "true")
            .list()
            .getItems()) {
      Map<String, String> data = cm.getData();
      if (data == null || !data.containsKey("commands.yaml")) {
        continue;
      }
      JsonNode info = JSON.readTree(data.getOrDefault("module.json", "{}"));
      JsonNode cmds = YAML.readTree(data.get("commands.yaml"));
      for (JsonNode c : cmds.path("commands")) {
        out.add(
            new ModuleCommand(
                info.path("module").asText(),
                c,
                info.path("apiService").asText(),
                info.path("apiPort").asInt(8080),
                info.path("apiNamespace").asText(),
                info.path("apiBasePath").asText("")));
      }
    }
    return out;
  }

  @Override
  public Integer call() throws Exception {
    List<ModuleCommand> all = commands();
    if (words.isEmpty()) {
      List<List<String>> rows = new ArrayList<>();
      for (ModuleCommand c : all) {
        rows.add(List.of(c.name(), c.module(), c.spec().path("summary").asText("")));
      }
      System.out.print(Table.render(List.of("COMMAND", "MODULE", "SUMMARY"), rows));
      return 0;
    }
    ModuleCommand match = null;
    int used = 0;
    for (ModuleCommand c : all) {
      String[] parts = c.name().split(" ");
      if (parts.length <= words.size()
          && String.join(" ", words.subList(0, parts.length)).equals(c.name())
          && parts.length > used) {
        match = c;
        used = parts.length;
      }
    }
    if (match == null) {
      System.err.println(
          "no enabled module has the command \""
              + String.join(" ", words)
              + "\" (kubectl ssp run lists them; kubectl ssp module list shows the modules)");
      return 3;
    }
    Map<String, String> values = new LinkedHashMap<>(flags);
    if (application != null) {
      values.put("app", application);
    }
    List<String> rest = words.subList(used, words.size());
    int i = 0;
    for (JsonNode a : match.spec().path("args")) {
      if (i < rest.size()) {
        values.put(a.path("name").asText(), rest.get(i++));
      } else if (a.path("required").asBoolean()) {
        System.err.println("missing argument " + a.path("name").asText());
        return 2;
      }
    }
    for (JsonNode f : match.spec().path("flags")) {
      values.putIfAbsent(f.path("name").asText(), f.path("default").asText(""));
    }
    JsonNode req = match.spec().path("request");
    String path = fill(req.path("api").asText(), values, true);
    String method = req.path("method").asText("GET");
    String body =
        req.has("body") ? fill(JSON.writeValueAsString(req.get("body")), values, false) : null;
    String url =
        client.getConfiguration().getMasterUrl().replaceAll("/$", "")
            + "/api/v1/namespaces/"
            + match.namespace()
            + "/services/http:"
            + match.service()
            + ":"
            + match.port()
            + "/proxy"
            + match.basePath()
            + path;
    HttpRequest.Builder b =
        client.getHttpClient().newHttpRequestBuilder().uri(url).header("X-SSP-Token", token());
    if (body != null) {
      b.method(method, "application/json", body);
    } else if (!"GET".equals(method)) {
      b.method(method, "application/json", "{}");
    }
    HttpResponse<String> res =
        client.getHttpClient().sendAsync(b.build(), String.class).get(120, TimeUnit.SECONDS);
    if (res.code() / 100 != 2) {
      System.err.println(match.module() + ": " + res.code() + " " + res.body());
      return 1;
    }
    print(JSON.readTree(res.body()), match.spec().path("output"));
    return 0;
  }

  void print(JsonNode data, JsonNode output) throws Exception {
    if ("json".equals(this.output)) {
      System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(data));
      return;
    }
    if ("yaml".equals(this.output)) {
      System.out.println(YAML.writeValueAsString(data));
      return;
    }
    List<JsonNode> rows = new ArrayList<>();
    if (data.isArray()) {
      data.forEach(rows::add);
    } else {
      rows.add(data);
    }
    if (output.has("logs")) {
      String from = output.path("logs").path("from").asText("line");
      String prefix = output.path("logs").path("prefix").asText("");
      for (JsonNode r : rows) {
        System.out.println(
            fillJson(prefix, r)
                + (prefix.isEmpty() ? "" : " ")
                + r.path(from).asText(r.path("log").asText()));
      }
      return;
    }
    JsonNode table = output.path("table");
    String flatten = table.path("flatten").asText(null);
    if (flatten != null) {
      List<JsonNode> flat = new ArrayList<>();
      for (JsonNode r : rows) {
        for (JsonNode x : r.path(flatten)) {
          var merged = ((com.fasterxml.jackson.databind.node.ObjectNode) r.deepCopy());
          merged.setAll((com.fasterxml.jackson.databind.node.ObjectNode) x);
          flat.add(merged);
        }
      }
      rows = flat;
    }
    List<String> cols = new ArrayList<>();
    table.path("columns").forEach(c -> cols.add(c.asText()));
    if (cols.isEmpty() && !rows.isEmpty()) {
      rows.get(0).fieldNames().forEachRemaining(cols::add);
    }
    List<List<String>> out = new ArrayList<>();
    for (JsonNode r : rows) {
      List<String> line = new ArrayList<>();
      for (String c : cols) {
        JsonNode v = r.path(c);
        line.add(
            v.isMissingNode() || v.isNull() ? "" : v.isValueNode() ? v.asText() : v.toString());
      }
      out.add(line);
    }
    System.out.print(
        Table.render(cols.stream().map(c -> c.toUpperCase(java.util.Locale.ROOT)).toList(), out));
  }

  static String fill(String template, Map<String, String> values, boolean encode) {
    Matcher m = Pattern.compile("\\{([A-Za-z0-9_-]+)\\}").matcher(template);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String v = values.getOrDefault(m.group(1), "");
      m.appendReplacement(
          sb,
          Matcher.quoteReplacement(
              encode ? URLEncoder.encode(v, StandardCharsets.UTF_8) : v.replace("\"", "\\\"")));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  static String fillJson(String template, JsonNode row) {
    Matcher m = Pattern.compile("\\{([A-Za-z0-9_.-]+)\\}").matcher(template);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      m.appendReplacement(sb, Matcher.quoteReplacement(row.path(m.group(1)).asText("")));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  String token() {
    String t = client.getConfiguration().getAutoOAuthToken();
    if (t == null || t.isBlank()) {
      t = client.getConfiguration().getOauthToken();
    }
    if (t == null || t.isBlank()) {
      throw new IllegalStateException(
          "your kubeconfig has no token (certificate login); sign in with Entra ID");
    }
    return t;
  }
}
