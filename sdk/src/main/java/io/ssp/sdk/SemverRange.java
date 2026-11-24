package io.ssp.sdk;

import java.util.ArrayList;
import java.util.List;

/**
 * Semver versions and ranges for module dependencies (ADR-011). A range is space-separated
 * comparators that must all hold ({@code >=1.2.0 <2.0.0}), alternatives joined by {@code ||}, and
 * the shorthands {@code ^1.2.0}, {@code ~1.2.0}, {@code 1.x}, {@code *} and an exact version.
 * Pre-releases sort before their release.
 */
public final class SemverRange {
  private SemverRange() {}

  public record Version(int major, int minor, int patch, String pre)
      implements Comparable<Version> {
    public static Version parse(String v) {
      String s = v.trim();
      if (s.startsWith("v")) {
        s = s.substring(1);
      }
      String pre = null;
      int dash = s.indexOf('-');
      if (dash >= 0) {
        pre = s.substring(dash + 1);
        s = s.substring(0, dash);
      }
      int plus = s.indexOf('+');
      if (plus >= 0) {
        s = s.substring(0, plus);
      }
      String[] p = s.split("\\.");
      return new Version(
          num(p, 0), p.length > 1 ? num(p, 1) : 0, p.length > 2 ? num(p, 2) : 0, pre);
    }

    private static int num(String[] p, int i) {
      String x = p[i];
      return x.equals("x") || x.equals("X") || x.equals("*") ? 0 : Integer.parseInt(x);
    }

    @Override
    public int compareTo(Version o) {
      int c = Integer.compare(major, o.major);
      if (c == 0) c = Integer.compare(minor, o.minor);
      if (c == 0) c = Integer.compare(patch, o.patch);
      if (c != 0) return c;
      if (pre == null) return o.pre == null ? 0 : 1;
      if (o.pre == null) return -1;
      return pre.compareTo(o.pre);
    }

    @Override
    public String toString() {
      return major + "." + minor + "." + patch + (pre == null ? "" : "-" + pre);
    }
  }

  /** True when the version satisfies the range (an empty range matches everything). */
  public static boolean satisfies(String version, String range) {
    if (range == null || range.isBlank() || range.trim().equals("*")) {
      return true;
    }
    Version v = Version.parse(version);
    for (String alt : range.split("\\|\\|")) {
      if (all(v, alt.trim())) {
        return true;
      }
    }
    return false;
  }

  private static boolean all(Version v, String set) {
    for (String c : expand(set)) {
      if (!holds(v, c)) {
        return false;
      }
    }
    return true;
  }

  /** Shorthands to plain comparators. */
  static List<String> expand(String set) {
    List<String> out = new ArrayList<>();
    for (String raw : set.split("\\s+")) {
      String c = raw.trim();
      if (c.isEmpty() || c.equals("*")) {
        continue;
      }
      if (c.startsWith("^")) {
        Version b = Version.parse(c.substring(1));
        out.add(">=" + b);
        out.add(
            "<"
                + (b.major() > 0
                    ? (b.major() + 1) + ".0.0"
                    : b.minor() > 0 ? "0." + (b.minor() + 1) + ".0" : "0.0." + (b.patch() + 1)));
      } else if (c.startsWith("~")) {
        Version b = Version.parse(c.substring(1));
        out.add(">=" + b);
        out.add("<" + b.major() + "." + (b.minor() + 1) + ".0");
      } else if (c.matches("^[0-9]+\\.(x|X|\\*)(\\.(x|X|\\*))?$")) {
        int major = Integer.parseInt(c.substring(0, c.indexOf('.')));
        out.add(">=" + major + ".0.0");
        out.add("<" + (major + 1) + ".0.0");
      } else if (c.matches("^[0-9]+\\.[0-9]+\\.(x|X|\\*)$")) {
        Version b = Version.parse(c);
        out.add(">=" + b.major() + "." + b.minor() + ".0");
        out.add("<" + b.major() + "." + (b.minor() + 1) + ".0");
      } else {
        out.add(c);
      }
    }
    return out;
  }

  private static boolean holds(Version v, String c) {
    String op;
    String rest;
    if (c.startsWith(">=") || c.startsWith("<=")) {
      op = c.substring(0, 2);
      rest = c.substring(2);
    } else if (c.startsWith(">") || c.startsWith("<") || c.startsWith("=")) {
      op = c.substring(0, 1);
      rest = c.substring(1);
    } else {
      op = "=";
      rest = c;
    }
    int cmp = v.compareTo(Version.parse(rest));
    return switch (op) {
      case ">=" -> cmp >= 0;
      case "<=" -> cmp <= 0;
      case ">" -> cmp > 0;
      case "<" -> cmp < 0;
      default -> cmp == 0;
    };
  }
}
