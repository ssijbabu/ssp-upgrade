package io.ssp.modules.git.gitea;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.git.PlatformRepositoriesSpec.Approval;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ApprovalsTest {

  static JsonNode json(String s) {
    try {
      return Serialization.jsonMapper().readTree(s.replace('\'', '"'));
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static Approval rule(String repo, String path, String... groups) {
    Approval a = new Approval();
    a.repository = repo;
    a.path = path;
    a.groups = List.of(groups);
    return a;
  }

  static final Map<String, List<String>> TEAMS =
      Map.of(
          "operators", List.of("operator"),
          "platform-engineers", List.of("ssp-admin"));

  /** The fleet's branch: both teams may approve, ssp/approval required. */
  static final JsonNode FLEET =
      json(
          "{'required_approvals': 1, 'enable_approvals_whitelist': true,"
              + " 'approvals_whitelist_teams': ['operators', 'platform-engineers'],"
              + " 'approvals_whitelist_username': [], 'enable_status_check': true,"
              + " 'status_check_contexts': ['ssp/approval']}");

  @Test
  void giteaEnforcesOnlyWholeRepositoryRulesWithExactlyTheRulesTeams() {
    JsonNode releases =
        json(
            "{'required_approvals': 1, 'enable_approvals_whitelist': true,"
                + " 'approvals_whitelist_teams': ['operators'], 'approvals_whitelist_username': []}");
    assertThat(Approvals.nativeRule(rule("releases", "/", "operators"), releases)).isTrue();
    // A folder rule: Gitea cannot tell folders apart.
    assertThat(Approvals.nativeRule(rule("fleet", "/pr/", "operators"), releases)).isFalse();
    // The branch lets more teams approve than the rule allows.
    assertThat(Approvals.nativeRule(rule("releases", "/", "operators"), FLEET)).isFalse();
    // Approvers named one by one could be anyone.
    JsonNode byName =
        json(
            "{'required_approvals': 1, 'enable_approvals_whitelist': true,"
                + " 'approvals_whitelist_teams': ['platform-engineers'],"
                + " 'approvals_whitelist_username': ['someone']}");
    assertThat(Approvals.nativeRule(rule("platform", "/", "platform-engineers"), byName)).isFalse();
    assertThat(Approvals.nativeRule(rule("platform", "/", "platform-engineers"), null)).isFalse();
  }

  @Test
  void aFolderRuleIsEnforcedWhenTheBranchRequiresTheCheck() {
    var s =
        Approvals.state(
            rule("fleet", "/pr/", "operators", "platform-engineers"), FLEET, false, TEAMS);
    assertThat(s.enforced).isTrue();
    assertThat(s.enforcedBy).isEqualTo("ssp-check");

    JsonNode noCheck =
        json(
            "{'required_approvals': 1, 'enable_approvals_whitelist': true,"
                + " 'approvals_whitelist_teams': ['operators']}");
    s = Approvals.state(rule("fleet", "/np/", "platform-engineers"), noCheck, false, TEAMS);
    assertThat(s.enforced).isFalse();
    assertThat(s.message)
        .contains("does not require the status check ssp/approval")
        .contains("team platform-engineers is not among the branch's approvers");

    s = Approvals.state(rule("fleet", "/np/", "sre"), null, false, Map.of());
    assertThat(s.message).contains("no team sre").contains("the branch is not protected");
  }

  @Test
  void theCheckNeedsAnApprovalFromTheFoldersGroups() {
    List<Approval> rules =
        List.of(
            rule("fleet", "/np/", "platform-engineers"),
            rule("fleet", "/pr/", "operators", "platform-engineers"));
    JsonNode none = json("[]");
    JsonNode byOperator = json("[{'state': 'APPROVED', 'user': {'login': 'operator'}}]");
    JsonNode byAdmin = json("[{'state': 'APPROVED', 'user': {'login': 'ssp-admin'}}]");

    var v = Approvals.verdict(List.of("pr/clusters/x.yaml"), rules, none, "developer", TEAMS);
    assertThat(v.state()).isEqualTo("failure");
    assertThat(v.description()).contains("/pr/ needs operators or platform-engineers");

    assertThat(
            Approvals.verdict(List.of("pr/clusters/x.yaml"), rules, byOperator, "developer", TEAMS)
                .state())
        .isEqualTo("success");
    // An Operator cannot approve a non-production change.
    v = Approvals.verdict(List.of("np/clusters/x.yaml"), rules, byOperator, "developer", TEAMS);
    assertThat(v.state()).isEqualTo("failure");
    assertThat(v.description()).contains("/np/ needs platform-engineers");
    // A change to both folders needs both rules.
    v = Approvals.verdict(List.of("np/a.yaml", "pr/a.yaml"), rules, byOperator, "developer", TEAMS);
    assertThat(v.state()).isEqualTo("failure");
    assertThat(
            Approvals.verdict(List.of("np/a.yaml", "pr/a.yaml"), rules, byAdmin, "developer", TEAMS)
                .state())
        .isEqualTo("success");
    // Files outside every rule.
    v = Approvals.verdict(List.of("README.md"), rules, none, "developer", TEAMS);
    assertThat(v.state()).isEqualTo("success");
    assertThat(v.description()).isEqualTo("No approval rule applies");
  }

  @Test
  void staleDismissedAndOwnApprovalsDoNotCount() {
    List<Approval> rules = List.of(rule("fleet", "/pr/", "operators"));
    List<String> files = List.of("pr/environments/pr.yaml");
    assertThat(
            Approvals.verdict(
                    files,
                    rules,
                    json("[{'state': 'APPROVED', 'stale': true, 'user': {'login': 'operator'}}]"),
                    "developer",
                    TEAMS)
                .state())
        .isEqualTo("failure");
    assertThat(
            Approvals.verdict(
                    files,
                    rules,
                    json(
                        "[{'state': 'APPROVED', 'dismissed': true, 'user': {'login': 'operator'}}]"),
                    "developer",
                    TEAMS)
                .state())
        .isEqualTo("failure");
    assertThat(
            Approvals.verdict(
                    files,
                    rules,
                    json("[{'state': 'APPROVED', 'user': {'login': 'operator'}}]"),
                    "operator",
                    TEAMS)
                .state())
        .isEqualTo("failure");
    assertThat(
            Approvals.verdict(
                    files,
                    rules,
                    json("[{'state': 'REQUEST_CHANGES', 'user': {'login': 'operator'}}]"),
                    "developer",
                    TEAMS)
                .state())
        .isEqualTo("failure");
  }

  @Test
  void aPostedVerdictIsNotPostedAgain() {
    var v = new Approvals.Verdict("success", "Approved by the required groups");
    assertThat(
            Checks.posted(
                json(
                    "[{'context': 'ssp/approval', 'status': 'success', 'description': 'Approved by"
                        + " the required groups'}, {'context': 'ssp/approval', 'status':"
                        + " 'failure', 'description': 'x'}]"),
                v))
        .isTrue();
    assertThat(
            Checks.posted(
                json("[{'context': 'ssp/approval', 'status': 'failure', 'description': 'x'}]"), v))
        .isFalse();
    assertThat(Checks.posted(json("[]"), v)).isFalse();
  }

  @Test
  void hostUrlsNameTheOrganisation() {
    assertThat(Hosts.serverAndOrg("http://hub-control-plane:30300/ssp/"))
        .containsExactly("http://hub-control-plane:30300", "ssp");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> Hosts.serverAndOrg("http://gitea:3000"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void linksPointWhereBrowsersReachGitea() {
    GiteaClient g =
        new GiteaClient("http://hub-control-plane:30300", "ssp", null, "http://localhost:3000/ssp");
    assertThat(g.link("http://hub-control-plane:30300/ssp/fleet/pulls/3"))
        .isEqualTo("http://localhost:3000/ssp/fleet/pulls/3");
    assertThat(g.link("https://elsewhere/x")).isEqualTo("https://elsewhere/x");
    assertThat(g.webOrg()).isEqualTo("http://localhost:3000/ssp");
  }
}
