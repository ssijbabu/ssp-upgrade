package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Required;

/** A CEL rule, written as {@code ${...}}, checked against a component before it is rendered. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TemplateValidation {

  @Required
  @JsonPropertyDescription("CEL expression in ${...} that must be true.")
  public String rule;

  @Required
  @JsonPropertyDescription("Message shown when the rule is false.")
  public String message;

  public TemplateValidation() {}

  public TemplateValidation(String rule, String message) {
    this.rule = rule;
    this.message = message;
  }
}
