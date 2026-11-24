package io.ssp.controllers.cluster;

/** Compares Kubernetes versions such as {@code v1.36.1}. Pre-release suffixes are ignored. */
public final class SemVer {

  private SemVer() {}

  public static int compare(String a, String b) {
    int[] x = parse(a);
    int[] y = parse(b);
    for (int i = 0; i < 3; i++) {
      int c = Integer.compare(x[i], y[i]);
      if (c != 0) {
        return c;
      }
    }
    return 0;
  }

  static int[] parse(String v) {
    String s = v.startsWith("v") ? v.substring(1) : v;
    int dash = s.indexOf('-');
    if (dash >= 0) {
      s = s.substring(0, dash);
    }
    String[] parts = s.split("\\.");
    int[] out = new int[3];
    for (int i = 0; i < 3 && i < parts.length; i++) {
      out[i] = Integer.parseInt(parts[i]);
    }
    return out;
  }
}
