package io.ssp.api.modules;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The render-hook wire protocol (ADR-013 contract 6), shared by core (the caller) and the module
 * SDK (the server). JSON over HTTP POST to the hook's path with {@code ?phase=}.
 */
public final class Hooks {
  private Hooks() {}

  /** What core sends. Objects are plain JSON (the Kubernetes objects as they are). */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Request {
    public String phase;
    public String application;
    public String environment;

    /** The Component (Freeze) or the ReleaseBinding (PreRender, PostRender). */
    public JsonNode binding;

    public JsonNode component;
    public JsonNode workload;
    public JsonNode release;
    public JsonNode environmentObject;

    /** PostRender: what core and earlier hooks rendered. */
    public List<ObjectNode> manifests = new ArrayList<>();

    /** PostRender: what earlier PreRender hooks gave as render inputs. */
    public Map<String, JsonNode> inputs = new LinkedHashMap<>();
  }

  /** What a hook answers. Every field is optional. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Response {
    /** Hold the binding: nothing is delivered now; core checks again after recheckSeconds. */
    public Outcome wait;

    /** Refuse: the binding is not Rendered (reason, message). */
    public Outcome fail;

    /** Freeze: the section to store in release.spec.extensions.<module>. */
    public JsonNode section;

    /** PreRender: environment variables to add to (or replace in) the container. */
    public Map<String, String> env = new LinkedHashMap<>();

    /** PreRender: replace the container image. */
    public String image;

    /** PreRender: render the component under another name (release lines). */
    public String rename;

    /** PreRender: values for later hooks (in Request.inputs) under the module's name. */
    public JsonNode inputs;

    /** PostRender: objects to add. */
    public List<ObjectNode> add = new ArrayList<>();

    /**
     * PostRender: the whole manifest list, when the hook rewrites it (only declared kinds may
     * change).
     */
    public List<ObjectNode> manifests;

    /** status.extensions.<module> on the binding. */
    public JsonNode status;

    /** Conditions the module sets on the binding (types prefixed with its group). */
    public List<Condition> conditions = new ArrayList<>();

    /** The binding's release is pending (not running yet): core keeps what runs. */
    public String pendingRelease;

    /** PostRender: deliver read-only (the work agent reports, but changes nothing; adoption). */
    public Boolean readOnly;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Outcome {
    public String reason;
    public String message;
    public Integer recheckSeconds;

    public Outcome() {}

    public Outcome(String reason, String message, Integer recheckSeconds) {
      this.reason = reason;
      this.message = message;
      this.recheckSeconds = recheckSeconds;
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Condition {
    public String type;
    public String status;
    public String reason;
    public String message;

    public Condition() {}

    public Condition(String type, String status, String reason, String message) {
      this.type = type;
      this.status = status;
      this.reason = reason;
      this.message = message;
    }
  }
}
