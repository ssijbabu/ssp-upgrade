package io.ssp.modules.git.gitea;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.Condition;
import io.fabric8.kubernetes.api.model.ConditionBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.quarkus.scheduler.Scheduled;
import io.ssp.api.git.GitHost;
import io.ssp.api.git.GitHostSpec;
import io.ssp.api.git.GitHostStatus;
import io.ssp.api.git.PlatformRepositories;
import io.ssp.api.git.PlatformRepositoriesSpec;
import io.ssp.api.git.PlatformRepositoriesStatus;
import io.ssp.api.git.PlatformRepositoriesStatus.ApprovalState;
import io.ssp.sdk.git.GitApi;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jboss.logging.Logger;

/**
 * What this provider keeps up to date, every 30 seconds (ADR-015 decisions 2, 7 and 8):
 *
 * <ul>
 *   <li>each Gitea {@link GitHost}'s status: reachable, capabilities, link templates;
 *   <li>{@link PlatformRepositories} status, when the fleet repository is on a Gitea host: each
 *       approval rule as Gitea enforces it, production integrity, and {@code PolicyEnforced};
 *   <li>the {@code ssp/approval} status check on open pull requests of repositories whose rules
 *       Gitea cannot enforce itself.
 * </ul>
 */
@ApplicationScoped
public class Checks {
  private static final Logger LOG = Logger.getLogger(Checks.class);

  static final List<String> CAPABILITIES =
      List.of(
          GitApi.PULL_REQUESTS_CAPABILITY,
          GitApi.FILES,
          GitApi.REPOSITORIES,
          GitApi.EVENTS,
          GitApi.FLUX_SOURCE,
          GitApi.FLUX_NOTIFICATION,
          GitApi.APPROVALS);

  private final KubernetesClient client;
  private final Hosts hosts;

  public Checks(KubernetesClient client, Hosts hosts) {
    this.client = client;
    this.hosts = hosts;
  }

  @Scheduled(
      every = "30s",
      delayed = "5s",
      concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  void run() {
    for (GitHost h : hosts.list()) {
      try {
        host(h);
      } catch (RuntimeException e) {
        LOG.warnf("GitHost %s: %s", h.getMetadata().getName(), e.getMessage());
      }
    }
    try {
      platform();
    } catch (RuntimeException e) {
      LOG.warnf("PlatformRepositories: %s", e.getMessage());
    }
  }

  // ---- GitHost --------------------------------------------------------------------------------

  void host(GitHost h) {
    GitHostStatus st = new GitHostStatus();
    st.observedGeneration = h.getMetadata().getGeneration();
    String reason;
    String message;
    boolean ready = false;
    try {
      GiteaClient g = hosts.client(h);
      String version = g.version();
      if (!g.orgExists()) {
        reason = "NoOrganisation";
        message = "Gitea " + version + " has no organisation " + g.org();
      } else if (h.getSpec().auth != null
          && h.getSpec().auth.secretRef != null
          && !g.authenticated()) {
        reason = "Unauthorized";
        message = "Gitea refuses the token of Secret " + h.getSpec().auth.secretRef.name;
      } else {
        ready = true;
        reason = "Reachable";
        message = "Gitea " + version + ", organisation " + g.org();
        st.capabilities = new ArrayList<>(CAPABILITIES);
        if (g.signs()) {
          st.capabilities.add(GitApi.SIGNED_COMMITS);
        }
      }
      String web = g.webOrg();
      st.links = new GitHostStatus.Links();
      st.links.repository = web + "/{repo}";
      st.links.file = web + "/{repo}/src/branch/{ref}/{path}";
      st.links.pullRequest = web + "/{repo}/pulls/{number}";
    } catch (IOException | IllegalArgumentException e) {
      reason = "Unreachable";
      message = e.getMessage();
    }
    st.conditions = List.of(condition("Ready", ready, reason, message, h.getStatus()));
    if (!same(h.getStatus(), st)) {
      client
          .resources(GitHost.class)
          .withName(h.getMetadata().getName())
          .editStatus(x -> {
            x.setStatus(st);
            return x;
          });
    }
  }

  // ---- PlatformRepositories -------------------------------------------------------------------

  void platform() {
    PlatformRepositories p =
        client.resources(PlatformRepositories.class).withName(PlatformRepositories.NAME).get();
    if (p == null || p.getSpec() == null || p.getSpec().fleet == null) {
      return;
    }
    GitHost fleetHost = client.resources(GitHost.class).withName(p.getSpec().fleet.host).get();
    // The provider of the fleet's host reports for the whole object (ADR-015 decision 7).
    if (fleetHost == null || !GitHostSpec.GITEA.equals(fleetHost.getSpec().provider)) {
      return;
    }
    PlatformRepositoriesStatus st = new PlatformRepositoriesStatus();
    st.observedGeneration = p.getMetadata().getGeneration();
    List<String> problems = new ArrayList<>();
    Map<String, GiteaClient> clients = new HashMap<>();
    for (String role :
        List.of(
            PlatformRepositoriesSpec.FLEET,
            PlatformRepositoriesSpec.PLATFORM,
            PlatformRepositoriesSpec.RELEASES)) {
      PlatformRepositoriesSpec.Repository r = p.getSpec().role(role);
      if (r == null) {
        continue;
      }
      try {
        GitHost h = client.resources(GitHost.class).withName(r.host).get();
        if (h == null) {
          problems.add(role + ": no GitHost " + r.host);
          continue;
        }
        if (!GitHostSpec.GITEA.equals(h.getSpec().provider)) {
          problems.add(
              role
                  + ": host "
                  + r.host
                  + " is checked by the "
                  + h.getSpec().provider
                  + " provider, which is not available");
          continue;
        }
        GiteaClient g = hosts.client(h);
        if (g.repository(r.name) == null) {
          problems.add(role + ": no repository " + r.name + " on " + r.host);
          continue;
        }
        clients.put(role, g);
      } catch (IOException e) {
        problems.add(role + ": " + e.getMessage());
      }
    }
    for (PlatformRepositoriesSpec.Approval rule : p.getSpec().approvals) {
      GiteaClient g = clients.get(rule.repository);
      PlatformRepositoriesSpec.Repository r = p.getSpec().role(rule.repository);
      if (g == null || r == null) {
        ApprovalState s = new ApprovalState();
        s.repository = rule.repository;
        s.path = rule.path;
        s.enforced = false;
        s.message =
            r == null
                ? "no " + rule.repository + " repository"
                : "the repository cannot be checked";
        st.approvals.add(s);
        continue;
      }
      try {
        JsonNode protection = g.branchProtection(r.name, r.branch);
        Map<String, List<String>> teams = new HashMap<>();
        for (String t : rule.groups) {
          teams.put(t, g.teamMembers(t));
        }
        st.approvals.add(
            Approvals.state(rule, protection, Approvals.nativeRule(rule, protection), teams));
      } catch (IOException e) {
        ApprovalState s = new ApprovalState();
        s.repository = rule.repository;
        s.path = rule.path;
        s.enforced = false;
        s.message = e.getMessage();
        st.approvals.add(s);
      }
    }
    for (ApprovalState s : st.approvals) {
      if (!s.enforced) {
        problems.add(s.repository + " " + s.path + ": " + s.message);
      }
    }
    problems.addAll(integrity(p, clients));
    boolean ok = problems.isEmpty();
    st.conditions =
        List.of(
            condition(
                PlatformRepositoriesStatus.POLICY_ENFORCED,
                ok,
                ok ? "Enforced" : "NotEnforced",
                ok
                    ? "every approval rule and production integrity are in place"
                    : String.join("; ", problems),
                p.getStatus()));
    if (!same(p.getStatus(), st)) {
      client
          .resources(PlatformRepositories.class)
          .withName(PlatformRepositories.NAME)
          .editStatus(x -> {
            x.setStatus(st);
            return x;
          });
    }
    approvalChecks(p, clients, st);
  }

  /** Production integrity (decision 8) for the repositories production reads. */
  static List<String> integrity(PlatformRepositories p, Map<String, GiteaClient> clients) {
    List<String> out = new ArrayList<>();
    for (String role : List.of(PlatformRepositoriesSpec.FLEET, PlatformRepositoriesSpec.RELEASES)) {
      GiteaClient g = clients.get(role);
      PlatformRepositoriesSpec.Repository r = p.getSpec().role(role);
      if (g == null || r == null) {
        continue;
      }
      if ("signedArtifact".equals(p.getSpec().productionIntegrity)) {
        out.add(
            role + ": the Gitea provider has no signed-artifact pipeline yet; use signedCommits");
        continue;
      }
      if (!g.signs()) {
        out.add(role + ": Gitea has no signing key, so its merges are not signed");
        continue;
      }
      try {
        JsonNode repo = g.repository(r.name);
        if (repo != null
            && (repo.path("allow_rebase").asBoolean(false)
                || repo.path("allow_rebase_explicit").asBoolean(false))) {
          out.add(role + ": rebase merges are allowed; Gitea does not sign them as a merge");
        }
      } catch (IOException e) {
        out.add(role + ": " + e.getMessage());
      }
    }
    return out;
  }

  /**
   * Posts ssp/approval on the open pull requests of repositories with rules Gitea cannot enforce.
   */
  void approvalChecks(
      PlatformRepositories p, Map<String, GiteaClient> clients, PlatformRepositoriesStatus st) {
    Map<String, List<PlatformRepositoriesSpec.Approval>> byRole = new HashMap<>();
    for (int i = 0; i < p.getSpec().approvals.size(); i++) {
      PlatformRepositoriesSpec.Approval rule = p.getSpec().approvals.get(i);
      byRole.computeIfAbsent(rule.repository, k -> new ArrayList<>()).add(rule);
    }
    for (var e : byRole.entrySet()) {
      boolean needsCheck =
          st.approvals.stream()
              .anyMatch(
                  s -> s.repository.equals(e.getKey()) && Approvals.SSP_CHECK.equals(s.enforcedBy));
      GiteaClient g = clients.get(e.getKey());
      PlatformRepositoriesSpec.Repository r = p.getSpec().role(e.getKey());
      if (!needsCheck || g == null || r == null) {
        continue;
      }
      try {
        Map<String, List<String>> teams = new HashMap<>();
        for (var rule : e.getValue()) {
          for (String t : rule.groups) {
            if (!teams.containsKey(t)) {
              List<String> m = g.teamMembers(t);
              teams.put(t, m == null ? List.of() : m);
            }
          }
        }
        for (JsonNode pr : g.openPullRequestsRaw(r.name)) {
          if (!r.branch.equals(pr.path("base").path("ref").asText())) {
            continue;
          }
          int number = pr.path("number").asInt();
          String sha = pr.path("head").path("sha").asText();
          Approvals.Verdict v =
              Approvals.verdict(
                  g.changedFiles(r.name, number),
                  e.getValue(),
                  g.reviews(r.name, number),
                  pr.path("user").path("login").asText(),
                  teams);
          if (!posted(g.statuses(r.name, sha), v)) {
            g.status(r.name, sha, v.state(), GitApi.APPROVAL_CHECK, v.description());
            LOG.infof("%s #%d: %s %s", r.name, number, v.state(), v.description());
          }
        }
      } catch (IOException ex) {
        LOG.warnf("%s approval check: %s", e.getKey(), ex.getMessage());
      }
    }
  }

  /** Whether the newest ssp/approval status already says this. */
  static boolean posted(JsonNode statuses, Approvals.Verdict v) {
    for (JsonNode s : statuses) {
      if (GitApi.APPROVAL_CHECK.equals(s.path("context").asText())) {
        return v.state().equals(s.path("status").asText(s.path("state").asText()))
            && v.description().equals(s.path("description").asText());
      }
    }
    return false;
  }

  // ---- Helpers --------------------------------------------------------------------------------

  /** A condition, keeping its transition time when the status does not change. */
  static Condition condition(
      String type, boolean ok, String reason, String message, Object oldStatus) {
    String status = ok ? "True" : "False";
    String since = Instant.now().toString();
    List<Condition> old =
        oldStatus instanceof GitHostStatus g
            ? g.conditions
            : oldStatus instanceof PlatformRepositoriesStatus p ? p.conditions : List.of();
    for (Condition c : old == null ? List.<Condition>of() : old) {
      if (type.equals(c.getType()) && status.equals(c.getStatus())) {
        since = c.getLastTransitionTime();
      }
    }
    return new ConditionBuilder()
        .withType(type)
        .withStatus(status)
        .withReason(reason)
        .withMessage(message == null ? "" : message)
        .withLastTransitionTime(since)
        .build();
  }

  /** Whether two statuses say the same (ignoring nothing; conditions keep their times). */
  static boolean same(Object a, Object b) {
    var m = io.fabric8.kubernetes.client.utils.Serialization.jsonMapper();
    return a != null && Objects.equals(m.valueToTree(a), m.valueToTree(b));
  }
}
