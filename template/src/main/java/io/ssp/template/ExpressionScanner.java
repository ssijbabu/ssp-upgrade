package io.ssp.template;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds {@code ${...}} expressions in a string, as OpenChoreo's engine does: braces are counted
 * (so map literals work), quoted strings are skipped, and a nested {@code ${} is an error.
 */
final class ExpressionScanner {

  /** One expression: the range {@code [start, end)} of {@code ${...}} and the text inside. */
  record Span(int start, int end, String inner) {}

  private ExpressionScanner() {}

  static List<Span> find(String s) {
    List<Span> out = new ArrayList<>();
    int i = 0;
    while (i < s.length()) {
      int start = s.indexOf("${", i);
      if (start < 0) {
        break;
      }
      int depth = 1;
      int pos = start + 2;
      boolean single = false;
      boolean dbl = false;
      boolean escaped = false;
      while (pos < s.length() && depth > 0) {
        char c = s.charAt(pos);
        switch (c) {
          case '\\' -> escaped = (single || dbl) && !escaped;
          case '\'' -> {
            if (!dbl && !escaped) {
              single = !single;
            }
            escaped = false;
          }
          case '"' -> {
            if (!single && !escaped) {
              dbl = !dbl;
            }
            escaped = false;
          }
          case '{' -> {
            if (!single && !dbl) {
              depth++;
            }
            escaped = false;
          }
          case '}' -> {
            if (!single && !dbl) {
              depth--;
            }
            escaped = false;
          }
          case '$' -> {
            if (!single && !dbl && pos + 1 < s.length() && s.charAt(pos + 1) == '{') {
              throw new TemplateException(
                  "nested ${ in "
                      + TemplateException.fragment(s.substring(start, pos + 2))
                      + ": quote the inner one");
            }
            escaped = false;
          }
          default -> escaped = false;
        }
        pos++;
      }
      if (depth != 0) {
        throw new TemplateException(
            "unclosed ${ in " + TemplateException.fragment(s.substring(start)));
      }
      out.add(new Span(start, pos, s.substring(start + 2, pos - 1)));
      i = pos;
    }
    return out;
  }
}
