package io.ssp.core.conversion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/**
 * The CRD conversion webhook of the ssp.io core kinds (migration/api-changes.md): {@code v1alpha1}
 * and {@code v1beta1} (same schema) to and from {@code v1beta2}.
 */
@Path("/convert")
public class ConversionResource {

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public String convert(String body) throws java.io.IOException {
    JsonNode review = Serialization.jsonMapper().readTree(body);
    JsonNode request = review.path("request");
    String desired = request.path("desiredAPIVersion").asText();
    ObjectNode out = Serialization.jsonMapper().createObjectNode();
    out.put("apiVersion", review.path("apiVersion").asText("apiextensions.k8s.io/v1"));
    out.put("kind", "ConversionReview");
    ObjectNode response = out.putObject("response");
    response.put("uid", request.path("uid").asText());
    ArrayNode converted = response.putArray("convertedObjects");
    try {
      for (JsonNode o : request.path("objects")) {
        converted.add(convert((ObjectNode) o, desired));
      }
      response.putObject("result").put("status", "Success");
    } catch (RuntimeException e) {
      response.remove("convertedObjects");
      response
          .putObject("result")
          .put("status", "Failure")
          .put("message", String.valueOf(e.getMessage()));
    }
    return out.toString();
  }

  static ObjectNode convert(ObjectNode object, String desiredApiVersion) {
    String from = version(object.path("apiVersion").asText());
    String to = version(desiredApiVersion);
    ObjectNode out;
    if (from.equals(to)) {
      out = object.deepCopy();
    } else if (to.equals("v1beta2")) {
      out = LegacyShape.up(object);
    } else if (from.equals("v1beta2")) {
      out = LegacyShape.down(object);
    } else {
      out = object.deepCopy(); // v1alpha1 <-> v1beta1: the same schema
    }
    out.put("apiVersion", desiredApiVersion);
    return out;
  }

  private static String version(String apiVersion) {
    int slash = apiVersion.indexOf('/');
    return slash < 0 ? apiVersion : apiVersion.substring(slash + 1);
  }
}
