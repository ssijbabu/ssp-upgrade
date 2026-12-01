package io.ssp.modules.git.gitea;

import com.fasterxml.jackson.databind.JsonNode;
import io.ssp.sdk.git.GitApi;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import org.jboss.logging.Logger;

/** The Git host contract (ADR-015, {@link GitApi}) for Gitea hosts. */
@Path(GitApi.BASE)
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class GitResource {
  private static final Logger LOG = Logger.getLogger(GitResource.class);

  private final Hosts hosts;

  public GitResource(Hosts hosts) {
    this.hosts = hosts;
  }

  @POST
  @Path("/file")
  public Response file(GitApi.FileRequest req) {
    return answer(() -> {
      GiteaClient g = hosts.client(need(req.host, "host"));
      String ref = req.ref == null ? "main" : req.ref;
      GiteaClient.FileAt f = g.file(need(req.repo, "repo"), need(req.path, "path"), ref);
      GitApi.FileContent out = new GitApi.FileContent();
      out.exists = f != null;
      out.content = f == null ? null : f.content();
      out.webUrl =
          g.webOrg()
              + "/"
              + req.repo
              + "/src/branch/"
              + ref
              + "/"
              + req.path.replaceFirst("^/", "");
      return out;
    });
  }

  @POST
  @Path("/pull-request")
  public Response pullRequest(GitApi.PullRequestRequest req) {
    return answer(() -> {
      need(req.repo, "repo");
      need(req.branch, "branch");
      need(req.title, "title");
      GitApi.PullRequest pr = hosts.client(need(req.host, "host")).pullRequest(req);
      LOG.infof("opened pull request #%d in %s/%s: %s", pr.number, req.host, req.repo, pr.url);
      return pr;
    });
  }

  @POST
  @Path("/pull-requests")
  public Response pullRequests(GitApi.RepositoryRequest req) {
    return answer(() -> {
      GitApi.PullRequests out = new GitApi.PullRequests();
      out.items = hosts.client(need(req.host, "host")).openPullRequests(need(req.repo, "repo"));
      return out;
    });
  }

  @POST
  @Path("/activity")
  public Response activity(GitApi.ActivityRequest req) {
    return answer(() -> {
      GitApi.Activity out = new GitApi.Activity();
      out.stamps =
          hosts
              .client(need(req.host, "host"))
              .activity(req.repos == null ? java.util.List.of() : req.repos);
      return out;
    });
  }

  @POST
  @Path("/repository")
  public Response repository(GitApi.RepositoryRequest req) {
    return answer(() -> {
      GiteaClient g = hosts.client(need(req.host, "host"));
      return info(g, g.repository(need(req.repo, "repo")));
    });
  }

  @POST
  @Path("/repository/create")
  public Response createRepository(GitApi.RepositoryRequest req) {
    return answer(() -> {
      GiteaClient g = hosts.client(need(req.host, "host"));
      JsonNode existing = g.repository(need(req.repo, "repo"));
      return info(g, existing != null ? existing : g.createRepository(req.repo, req.description));
    });
  }

  private static GitApi.RepositoryInfo info(GiteaClient g, JsonNode repo) {
    GitApi.RepositoryInfo out = new GitApi.RepositoryInfo();
    out.exists = repo != null;
    if (repo != null) {
      out.webUrl = g.link(repo.path("html_url").asText());
      out.cloneUrl = repo.path("clone_url").asText(null);
      out.defaultBranch = repo.path("default_branch").asText("main");
    }
    return out;
  }

  private static String need(String value, String what) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("give " + what);
    }
    return value;
  }

  interface Call {
    Object run() throws IOException;
  }

  static Response answer(Call call) {
    try {
      return Response.ok(call.run()).build();
    } catch (GiteaClient.NothingToChange e) {
      return Response.status(409).entity(new GitApi.Error(e.getMessage())).build();
    } catch (IllegalArgumentException e) {
      return Response.status(400).entity(new GitApi.Error(e.getMessage())).build();
    } catch (IOException e) {
      LOG.warn(e.getMessage());
      return Response.status(502).entity(new GitApi.Error(e.getMessage())).build();
    }
  }
}
