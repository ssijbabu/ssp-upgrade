package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "!(self.source in self.targets)",
    message = "an environment cannot promote to itself")
public class PromotionPathSpec {

  @Required
  @Pattern(KubernetesClusterSpec.DNS_LABEL)
  @JsonPropertyDescription("The environment a release must be healthy in first.")
  public String source;

  @Required
  @JsonPropertyDescription("Environments a release may move to from the source.")
  @Size(min = 1, max = 16)
  public List<String> targets = new ArrayList<>();
}
