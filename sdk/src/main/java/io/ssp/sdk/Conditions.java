package io.ssp.sdk;

import io.ssp.api.modules.Hooks;

/** Conditions a module reports through render hooks: their type carries the module's API group. */
public final class Conditions {
  private Conditions() {}

  public static Hooks.Condition of(
      String group, String type, boolean ok, String reason, String message) {
    return new Hooks.Condition(
        group + "/" + type, ok ? "True" : "False", reason, message == null ? "" : message);
  }

  /** True when the type is prefixed with the group (what core's admission checks). */
  public static boolean owned(String group, String type) {
    return type != null && type.startsWith(group + "/");
  }
}
