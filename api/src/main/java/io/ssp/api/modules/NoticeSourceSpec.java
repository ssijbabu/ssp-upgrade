package io.ssp.api.modules;


import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.generator.annotation.Required;
import java.util.ArrayList;
import java.util.List;

/** Resources the portal backend watches for this module. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class NoticeSourceSpec {
  @Required public String module;
  public List<Resource> resources = new ArrayList<>();

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Resource {
    public String group;
    public String version;
    @Required public String resource;
    public String fieldSelector;
  }
}
