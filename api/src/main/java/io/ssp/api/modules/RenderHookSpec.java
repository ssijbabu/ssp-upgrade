package io.ssp.api.modules;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import java.util.ArrayList;
import java.util.List;

/** Where core calls a module during a release's freeze or render, and what it may change. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RenderHookSpec {
  public static final String FREEZE = "Freeze";
  public static final String PRE_RENDER = "PreRender";
  public static final String POST_RENDER = "PostRender";

  @Required public String module;

  @Required
  @Pattern("^(Freeze|PreRender|PostRender)$")
  public String phase;

  @JsonPropertyDescription(
      "CEL over binding, release, environment; called when true (always when empty).")
  public String when;

  @Required public Service service;

  @JsonPropertyDescription("Kinds (apiVersion/kind) the hook may remove or replace in PostRender.")
  public List<String> kinds = new ArrayList<>();

  public int timeoutSeconds = 5;

  @Pattern("^(Fail|Ignore)$")
  public String failurePolicy = "Fail";

  @JsonPropertyDescription("Hooks of one phase run in ascending order, then by name.")
  public int order = 100;

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Service {
    @Required public String namespace;
    @Required public String name;
    public int port = 8080;
    public String path = "/render/v1";
  }
}
