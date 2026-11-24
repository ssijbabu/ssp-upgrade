package io.ssp.sdk;

import java.util.List;

/** Who called a module API: the portal user (from the signed header) or a hub identity. */
public record Caller(String user, List<String> groups) {
  public static final Caller ANONYMOUS = new Caller(null, List.of());

  public boolean known() {
    return user != null && !user.isBlank();
  }
}
