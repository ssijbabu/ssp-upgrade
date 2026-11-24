package io.ssp.cli;

import java.util.ArrayList;
import java.util.List;

/** Plain-text tables in the style of {@code kubectl get}. */
public final class Table {

  private Table() {}

  public static String render(List<String> headers, List<List<String>> rows) {
    int[] widths = new int[headers.size()];
    List<List<String>> all = new ArrayList<>();
    all.add(headers);
    all.addAll(rows);
    for (List<String> row : all) {
      for (int i = 0; i < widths.length; i++) {
        widths[i] = Math.max(widths[i], cell(row, i).length());
      }
    }
    StringBuilder out = new StringBuilder();
    for (List<String> row : all) {
      StringBuilder line = new StringBuilder();
      for (int i = 0; i < widths.length; i++) {
        String c = cell(row, i);
        line.append(c);
        if (i < widths.length - 1) {
          line.append(" ".repeat(widths[i] - c.length() + 3));
        }
      }
      out.append(line.toString().stripTrailing()).append('\n');
    }
    return out.toString();
  }

  private static String cell(List<String> row, int i) {
    String v = i < row.size() ? row.get(i) : null;
    return v == null ? "" : v;
  }
}
