package io.ssp.api.modules;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.ssp.api.v1alpha1.BasicStatus;
import java.util.ArrayList;
import java.util.List;

/** What the module manager did, per plane, and what keeps the module from being removed. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ModuleStatus extends BasicStatus {
  public static final String PENDING = "Pending";
  public static final String INSTALLING = "Installing";
  public static final String READY = "Ready";
  public static final String DEGRADED = "Degraded";
  public static final String REMOVING = "Removing";
  public static final String FAILED = "Failed";

  public String phase;
  public String observedVersion;

  /** The artifact digest the tag resolved to (sha256:...). */
  public String digest;

  public Planes planes = new Planes();
  public List<InUse> inUse = new ArrayList<>();

  /** The rules the module's service account gets, as the module's chart declares them. */
  public List<String> permissions = new ArrayList<>();

  /** Where to reach the module's API, for the portal proxy and the CLI. */
  public String api;

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Planes {
    public Control control;
    public List<AddOn> addOns = new ArrayList<>();
    public List<String> platformKinds = new ArrayList<>();
    public Experience experience;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Control {
    public String release;
    public String namespace;
    public boolean ready;
    public String message;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class AddOn {
    public String name;
    public int clusters;
    public int available;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Experience {
    public int views;
    public int forms;
    public int commands;
    public boolean bundle;
    public List<String> unsupportedSlots = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class InUse {
    public String what;
    public int count;
    public List<String> names = new ArrayList<>();

    public InUse() {}

    public InUse(String what, int count, List<String> names) {
      this.what = what;
      this.count = count;
      this.names = names;
    }
  }
}
