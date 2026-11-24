package io.ssp.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The portal's signed user header {@code X-SSP-User} (ADR-014): a compact JWS (HS256) with claims
 * {@code sub}, {@code groups}, {@code exp}. The key is the Secret {@code ssp-portal-user-signing}
 * that the module manager copies into every module namespace.
 */
public final class SignedUser {
  private SignedUser() {}

  public static final String HEADER = "X-SSP-User";

  /** The caller, or null when the token is missing, forged or expired. */
  public static Caller verify(String token, byte[] key, long nowEpochSeconds) {
    if (token == null || key == null || key.length == 0) {
      return null;
    }
    String[] parts = token.split("\\.");
    if (parts.length != 3) {
      return null;
    }
    byte[] expected = hmac(key, parts[0] + "." + parts[1]);
    byte[] given;
    try {
      given = Base64.getUrlDecoder().decode(parts[2]);
    } catch (IllegalArgumentException e) {
      return null;
    }
    if (!MessageDigest.isEqual(expected, given)) {
      return null;
    }
    try {
      JsonNode header =
          Serialization.jsonMapper().readTree(Base64.getUrlDecoder().decode(parts[0]));
      if (!"HS256".equals(header.path("alg").asText())) {
        return null;
      }
      JsonNode claims =
          Serialization.jsonMapper().readTree(Base64.getUrlDecoder().decode(parts[1]));
      if (claims.path("exp").asLong(0) < nowEpochSeconds) {
        return null;
      }
      List<String> groups = new ArrayList<>();
      claims.path("groups").forEach(g -> groups.add(g.asText()));
      return new Caller(claims.path("sub").asText(null), groups);
    } catch (java.io.IOException | IllegalArgumentException e) {
      return null;
    }
  }

  /** Signs claims (used by tests, and by core for its own calls to module APIs). */
  public static String sign(
      byte[] key, String user, List<String> groups, long expiresEpochSeconds) {
    Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
    String header =
        enc.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    String claims =
        enc.encodeToString(
            Serialization.asJson(Map.of("sub", user, "groups", groups, "exp", expiresEpochSeconds))
                .getBytes(StandardCharsets.UTF_8));
    return header + "." + claims + "." + enc.encodeToString(hmac(key, header + "." + claims));
  }

  private static byte[] hmac(byte[] key, String data) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
