package io.ssp.modules.git.gitea;

import com.fasterxml.jackson.databind.JsonNode;
import io.ssp.api.git.PlatformRepositoriesSpec.Approval;
import io.ssp.api.git.PlatformRepositoriesStatus.ApprovalState;
import io.ssp.sdk.git.GitApi;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How Gitea enforces SSP's approval rules (ADR-015 decision 7). Gitea has one approver list per
 * branch, so it enforces a rule itself only for the whole repository ({@code /}) and when the
 * branch's approvers are exactly the rule's groups; any other rule needs the ssp/approval status
 * check, which this provider posts. Pure.
 */
public final class Approvals {
  private Approvals() {}

  public static final String NATIVE = "native";
  public static final String SSP_CHECK = "ssp-check";

  /** Whether Gitea alone can enforce the rule, given the branch protection. */
  static boolean nativeRule(Approval rule, JsonNode protection) {
    if (!"/".equals(rule.path) || protection == null) {
      return false;
    }
    Set<String> teams = strings(protection.path("approvals_whitelist_teams"));
    return protection.path("required_approvals").asInt(0) >= 1
        && protection.path("enable_approvals_whitelist").asBoolean(false)
        && !teams.isEmpty()
        && rule.groups.containsAll(teams)
        && strings(protection.path("approvals_whitelist_username")).isEmpty();
  }

  /** The state of one rule on its repository's branch. */
  static ApprovalState state(
      Approval rule, JsonNode protection, boolean ruleIsNative, Map<String, List<String>> teams) {
    ApprovalState s = new ApprovalState();
    s.repository = rule.repository;
    s.path = rule.path;
    s.enforcedBy = ruleIsNative ? NATIVE : SSP_CHECK;
    List<String> problems = new ArrayList<>();
    for (String g : rule.groups) {
      if (teams.get(g) == null) {
        problems.add("no team " + g + " in the organisation");
      }
    }
    if (protection == null) {
      problems.add("the branch is not protected");
    } else {
      if (protection.path("required_approvals").asInt(0) < 1) {
        problems.add("the branch requires no approval");
      }
      if (!ruleIsNative) {
        boolean check =
            protection.path("enable_status_check").asBoolean(false)
                && strings(protection.path("status_check_contexts"))
                    .contains(GitApi.APPROVAL_CHECK);
        if (!check) {
          problems.add("the branch does not require the status check " + GitApi.APPROVAL_CHECK);
        }
        // Gitea counts only whitelisted approvers towards the required approvals: the rule's
        // groups must be among them, or their approval cannot merge the pull request.
        if (protection.path("enable_approvals_whitelist").asBoolean(false)) {
          Set<String> allowed = strings(protection.path("approvals_whitelist_teams"));
          for (String g : rule.groups) {
            if (!allowed.contains(g)) {
              problems.add("team " + g + " is not among the branch's approvers");
            }
          }
        }
      }
    }
    s.enforced = problems.isEmpty();
    s.message = problems.isEmpty() ? null : String.join("; ", problems);
    return s;
  }

  /** Whether a changed file is under a rule's folder. */
  static boolean under(String file, String path) {
    if ("/".equals(path)) {
      return true;
    }
    String f = file.startsWith("/") ? file : "/" + file;
    return f.startsWith(path);
  }

  /** The ssp/approval verdict on one pull request. */
  record Verdict(String state, String description) {}

  /**
   * success when every rule whose folder the pull request touches has an approval from a member of
   * one of its groups; otherwise failure naming who must approve. Stale and dismissed approvals do
   * not count, nor the author's own.
   */
  static Verdict verdict(
      List<String> files,
      List<Approval> rules,
      JsonNode reviews,
      String author,
      Map<String, List<String>> teams) {
    Set<String> approvers = new LinkedHashSet<>();
    for (JsonNode r : reviews) {
      if ("APPROVED".equals(r.path("state").asText())
          && !r.path("stale").asBoolean(false)
          && !r.path("dismissed").asBoolean(false)) {
        approvers.add(r.path("user").path("login").asText());
      }
    }
    approvers.remove(author);
    List<String> missing = new ArrayList<>();
    int touched = 0;
    for (Approval rule : rules) {
      if (files.stream().noneMatch(f -> under(f, rule.path))) {
        continue;
      }
      touched++;
      boolean ok = false;
      for (String g : rule.groups) {
        List<String> members = teams.getOrDefault(g, List.of());
        if (approvers.stream().anyMatch(members::contains)) {
          ok = true;
          break;
        }
      }
      if (!ok) {
        missing.add(rule.path + " needs " + String.join(" or ", rule.groups));
      }
    }
    if (!missing.isEmpty()) {
      return new Verdict("failure", "Approval missing: " + String.join("; ", missing));
    }
    return new Verdict(
        "success", touched == 0 ? "No approval rule applies" : "Approved by the required groups");
  }

  static Set<String> strings(JsonNode array) {
    Set<String> out = new LinkedHashSet<>();
    if (array != null && array.isArray()) {
      array.forEach(n -> out.add(n.asText()));
    }
    return out;
  }
}
