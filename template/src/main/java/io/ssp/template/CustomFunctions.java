package io.ssp.template;

import com.google.common.collect.ImmutableList;
import dev.cel.common.CelFunctionDecl;
import dev.cel.common.CelOverloadDecl;
import dev.cel.common.ast.CelExpr;
import dev.cel.common.types.ListType;
import dev.cel.common.types.MapType;
import dev.cel.common.types.SimpleType;
import dev.cel.parser.CelMacro;
import dev.cel.runtime.CelFunctionBinding;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * OpenChoreo's {@code oc_*} functions, re-implemented in Java (ADR-007): {@code oc_omit}, {@code
 * oc_merge}, {@code oc_generate_name}, {@code oc_dns_label}, {@code oc_hash}.
 */
final class CustomFunctions {

  /** What {@code oc_omit()} returns; a field or list item with this value is dropped. */
  static final String OMIT = "\u0000ssp:omit\u0000";

  private static final MapType STRING_MAP = MapType.create(SimpleType.STRING, SimpleType.DYN);
  private static final ListType STRING_LIST = ListType.create(SimpleType.STRING);

  private CustomFunctions() {}

  static List<CelFunctionDecl> declarations() {
    return List.of(
        CelFunctionDecl.newFunctionDeclaration(
            "oc_omit", CelOverloadDecl.newGlobalOverload("oc_omit", SimpleType.DYN)),
        CelFunctionDecl.newFunctionDeclaration(
            "oc_merge",
            CelOverloadDecl.newGlobalOverload(
                "oc_merge_map_map", STRING_MAP, STRING_MAP, STRING_MAP)),
        CelFunctionDecl.newFunctionDeclaration(
            "oc_generate_name",
            CelOverloadDecl.newGlobalOverload(
                "oc_generate_name_string", SimpleType.STRING, SimpleType.STRING),
            CelOverloadDecl.newGlobalOverload(
                "oc_generate_name_list", SimpleType.STRING, STRING_LIST)),
        CelFunctionDecl.newFunctionDeclaration(
            "oc_dns_label",
            CelOverloadDecl.newGlobalOverload(
                "oc_dns_label_string", SimpleType.STRING, SimpleType.STRING),
            CelOverloadDecl.newGlobalOverload("oc_dns_label_list", SimpleType.STRING, STRING_LIST)),
        CelFunctionDecl.newFunctionDeclaration(
            "oc_generate_name_limit",
            CelOverloadDecl.newGlobalOverload(
                "oc_generate_name_limit_int_string",
                SimpleType.STRING,
                SimpleType.INT,
                SimpleType.STRING),
            CelOverloadDecl.newGlobalOverload(
                "oc_generate_name_limit_int_list", SimpleType.STRING, SimpleType.INT, STRING_LIST)),
        CelFunctionDecl.newFunctionDeclaration(
            "oc_hash",
            CelOverloadDecl.newGlobalOverload(
                "oc_hash_string", SimpleType.STRING, SimpleType.STRING)));
  }

  @SuppressWarnings("unchecked")
  static List<CelFunctionBinding> bindings() {
    return List.of(
        CelFunctionBinding.from("oc_omit", List.of(), args -> OMIT),
        CelFunctionBinding.from(
            "oc_merge_map_map",
            Map.class,
            Map.class,
            (a, b) -> {
              Map<Object, Object> m = new LinkedHashMap<>((Map<Object, Object>) a);
              m.putAll((Map<Object, Object>) b);
              return m;
            }),
        CelFunctionBinding.from(
            "oc_generate_name_string", String.class, s -> name(MAX_NAME, List.of(s))),
        CelFunctionBinding.from(
            "oc_generate_name_list", List.class, l -> name(MAX_NAME, strings(l))),
        CelFunctionBinding.from(
            "oc_dns_label_string", String.class, s -> name(MAX_LABEL, List.of(s))),
        CelFunctionBinding.from("oc_dns_label_list", List.class, l -> name(MAX_LABEL, strings(l))),
        CelFunctionBinding.from(
            "oc_generate_name_limit_int_string",
            Long.class,
            String.class,
            (limit, s) -> nameWithLimit(limit, List.of(s))),
        CelFunctionBinding.from(
            "oc_generate_name_limit_int_list",
            Long.class,
            List.class,
            (limit, l) -> nameWithLimit(limit, strings(l))),
        CelFunctionBinding.from("oc_hash_string", String.class, CustomFunctions::hash));
  }

  /**
   * Variadic forms: {@code oc_merge(a, b, c)} is {@code oc_merge(oc_merge(a, b), c)}, and {@code
   * oc_generate_name(a, b)} / {@code oc_dns_label(a, b)} take their parts as a list.
   */
  static List<CelMacro> macros() {
    return List.of(
        CelMacro.newGlobalVarArgMacro(
            "oc_merge",
            (f, target, args) -> {
              if (args.size() <= 2) {
                return Optional.empty();
              }
              CelExpr acc = f.newGlobalCall("oc_merge", args.get(0), args.get(1));
              for (int i = 2; i < args.size(); i++) {
                acc = f.newGlobalCall("oc_merge", acc, args.get(i));
              }
              return Optional.of(acc);
            }),
        listMacro("oc_generate_name"),
        listMacro("oc_dns_label"),
        CelMacro.newGlobalVarArgMacro(
            "oc_generate_name_limit",
            (f, target, args) ->
                args.size() <= 2
                    ? Optional.empty()
                    : Optional.of(
                        f.newGlobalCall(
                            "oc_generate_name_limit",
                            args.get(0),
                            f.newList(ImmutableList.copyOf(args.subList(1, args.size())))))));
  }

  private static CelMacro listMacro(String function) {
    return CelMacro.newGlobalVarArgMacro(
        function,
        (f, target, args) ->
            args.size() <= 1
                ? Optional.empty()
                : Optional.of(f.newGlobalCall(function, f.newList(ImmutableList.copyOf(args)))));
  }

  private static List<String> strings(List<?> l) {
    List<String> out = new ArrayList<>();
    l.forEach(o -> out.add(String.valueOf(o)));
    return out;
  }

  static final int MAX_NAME = 253;
  static final int MAX_LABEL = 63;
  private static final int HASH_LENGTH = 8;

  private static String nameWithLimit(long limit, List<String> parts) {
    if (parts.isEmpty()) {
      throw new IllegalArgumentException("oc_generate_name_limit requires at least one name part");
    }
    int min = HASH_LENGTH + parts.size() * 2;
    if (limit < min || limit > MAX_NAME) {
      throw new IllegalArgumentException(
          "oc_generate_name_limit: maxLength "
              + limit
              + " is outside ["
              + min
              + ", "
              + MAX_NAME
              + "] for "
              + parts.size()
              + " name part(s)");
    }
    return name((int) limit, parts);
  }

  /**
   * OpenChoreo's {@code GenerateK8sNameWithLengthLimit}, exactly (names must not change between the
   * two platforms): each part lower-cased and sanitized, the parts truncated to share the room left
   * by the separators and an 8-character SHA-256 suffix of the original parts.
   */
  static String name(int limit, List<String> parts) {
    String hash = sha256(String.join("-", parts)).substring(0, HASH_LENGTH);
    int n = Math.max(parts.size(), 1);
    int maxBase = limit - HASH_LENGTH - (n - 1) - 1;
    int perPart = maxBase / n;
    int extra = maxBase % n;
    List<String> truncated = new ArrayList<>();
    for (int i = 0; i < parts.size(); i++) {
      String clean = sanitize(parts.get(i));
      int room = perPart + (i < extra ? 1 : 0);
      truncated.add(clean.length() > room ? clean.substring(0, Math.max(room, 0)) : clean);
    }
    String name = String.join("-", truncated) + "-" + hash;
    return name.replaceAll("^[^\\p{L}\\p{N}]+", "").replaceAll("[^\\p{L}\\p{N}]+$", "");
  }

  private static String sanitize(String s) {
    StringBuilder b = new StringBuilder();
    s.toLowerCase()
        .codePoints()
        .forEach(c ->
            b.appendCodePoint(
                Character.isLetter(c) || Character.isDigit(c) || c == '-' || c == '.' ? c : '-'));
    return b.toString().replaceAll("^[-.]+|[-.]+$", "");
  }

  private static String sha256(String s) {
    try {
      byte[] d =
          java.security.MessageDigest.getInstance("SHA-256")
              .digest(s.getBytes(StandardCharsets.UTF_8));
      return java.util.HexFormat.of().formatHex(d);
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** FNV-1a, 32 bits, as eight hex digits (same as OpenChoreo's {@code oc_hash}). */
  static String hash(String s) {
    int h = 0x811c9dc5;
    for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
      h ^= (b & 0xff);
      h *= 0x01000193;
    }
    return String.format("%08x", h);
  }
}
