package io.ssp.core.hooks;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.modules.RenderHook;
import io.ssp.api.modules.RenderHookSpec;
import jakarta.enterprise.context.ApplicationScoped;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * Calls render hooks. A hook that cannot be reached, times out or answers an error applies its
 * failure policy: {@code Fail} makes the call a {@code fail} outcome naming the module, {@code
 * Ignore} makes it an empty answer. Freeze and PostRender answers are cached by the digest of the
 * request (the same input gives the same answer); PreRender is never cached, because it reads live
 * state (resources ready, builds done).
 */
@ApplicationScoped
public class HookClient {
  private static final Logger LOG = Logger.getLogger(HookClient.class);
  private static final int CACHE = 2000;

  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
  private final Map<String, Hooks.Response> cache =
      java.util.Collections.synchronizedMap(
          new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Hooks.Response> e) {
              return size() > CACHE;
            }
          });

  /** Where core reaches a hook; overridable for tests and for running outside the hub. */
  protected String url(RenderHook hook) {
    var s = hook.getSpec().service;
    String path = s.path == null ? "/render/v1" : s.path;
    return "http://"
        + s.name
        + "."
        + s.namespace
        + ".svc:"
        + s.port
        + path
        + "?phase="
        + hook.getSpec().phase;
  }

  public Hooks.Response call(RenderHook hook, Hooks.Request request) {
    ObjectMapper mapper = Serialization.jsonMapper();
    String body;
    try {
      body = mapper.writeValueAsString(request);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
    boolean cacheable = !RenderHookSpec.PRE_RENDER.equals(hook.getSpec().phase);
    String key =
        hook.getMetadata().getName()
            + "@"
            + hook.getMetadata().getResourceVersion()
            + "/"
            + digest(body);
    if (cacheable) {
      Hooks.Response hit = cache.get(key);
      if (hit != null) {
        return hit;
      }
    }
    try {
      HttpRequest req =
          HttpRequest.newBuilder(URI.create(url(hook)))
              .timeout(Duration.ofSeconds(Math.max(1, hook.getSpec().timeoutSeconds)))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(body))
              .build();
      HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() >= 300) {
        return failure(hook, "answered " + res.statusCode() + ": " + abbreviate(res.body()));
      }
      Hooks.Response out = mapper.readValue(res.body(), Hooks.Response.class);
      if (cacheable && out.wait == null && out.fail == null) {
        cache.put(key, out);
      }
      return out;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return failure(hook, "interrupted");
    } catch (java.io.IOException e) {
      return failure(hook, "unreachable: " + e.getMessage());
    }
  }

  private Hooks.Response failure(RenderHook hook, String what) {
    String module = hook.getSpec().module;
    LOG.warnf("render hook %s of module %s %s", hook.getMetadata().getName(), module, what);
    Hooks.Response r = new Hooks.Response();
    if ("Ignore".equals(hook.getSpec().failurePolicy)) {
      return r;
    }
    r.fail =
        new Hooks.Outcome(
            "ModuleUnavailable",
            "module " + module + " (hook " + hook.getMetadata().getName() + ") " + what,
            30);
    return r;
  }

  static String digest(String s) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)))
          .substring(0, 24);
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String abbreviate(String s) {
    return s == null ? "" : s.length() <= 300 ? s : s.substring(0, 300) + "...";
  }
}
