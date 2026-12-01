import { coreServices, createBackendModule } from '@backstage/backend-plugin-api';
import { createTemplateAction, scaffolderActionsExtensionPoint } from '@backstage/plugin-scaffolder-node';
import { FileChange, GitClient, RepoRef, Role } from './git';
import { HubClient } from './hub';
import { withResource } from './platform';
import { parseDocument } from 'yaml';

/** "checkout" from "checkout", "system:default/checkout" or "default/checkout". */
export function applicationName(ref: string): string {
  return ref.split('/').pop()!.replace(/^system:/, '');
}

/**
 * The changes of a pull request: the files, and with `kustomize` each new file also listed in its
 * folder's kustomization.yaml (the platform repository lists every file).
 */
export function changes(files: { path: string; content: string }[], kustomize: boolean): FileChange[] {
  const out: FileChange[] = files.map(f => ({ path: f.path, content: f.content }));
  if (kustomize) {
    for (const f of files) {
      const slash = f.path.lastIndexOf('/');
      const dir = slash < 0 ? '' : f.path.substring(0, slash + 1);
      const file = f.path.substring(slash + 1);
      out.push({ path: `${dir}kustomization.yaml`, content: existing => withResource(existing, file) });
    }
  }
  return out;
}

/**
 * Changes to existing YAML files: each `set` key is a dotted path (`spec.accepted`) and its value.
 * Comments and the rest of the file stay; a file that is not there is an error, so a pull request
 * never creates half an object.
 */
export function edits(list: { path: string; set: Record<string, unknown> }[]): FileChange[] {
  return list.map(e => ({
    path: e.path,
    content: (existing: string | undefined) => {
      if (existing === undefined) {
        throw new Error(`${e.path} is not in the repository`);
      }
      const doc = parseDocument(existing);
      for (const [key, value] of Object.entries(e.set)) {
        doc.setIn(key.split('.'), value);
      }
      return doc.toString();
    },
  }));
}

/** Repository names from before ADR-015, as roles. */
const LEGACY: Record<string, { role: Role; stack?: string }> = {
  'fleet-np': { role: 'fleet', stack: 'np' },
  'fleet-pr': { role: 'fleet', stack: 'pr' },
  'releases-pr': { role: 'releases' },
};

/**
 * Where a template's pull request goes (ADR-015): a repository role, whose files are in the
 * stack's folder for fleet; or an application's own repository, on its host. Answers the
 * repository and the folder to put in front of each path.
 */
export async function target(
  git: GitClient,
  hub: HubClient,
  input: { repository?: string; repo?: string; application?: string; stack?: string },
): Promise<{ repo: RepoRef; folder: string }> {
  if (input.application) {
    const app = applicationName(input.application);
    const a = await hub.getApplication(app);
    if (!a?.spec?.repository?.url) {
      throw new Error(`application ${app} has no repository (spec.repository)`);
    }
    return { repo: await git.application(a), folder: '' };
  }
  const named = input.repository ?? input.repo;
  if (!named) {
    throw new Error('give repository (fleet, platform, releases) or application');
  }
  const legacy = LEGACY[named];
  const role = (legacy?.role ?? named) as Role;
  if (!['fleet', 'platform', 'releases'].includes(role)) {
    throw new Error(`repository ${named}: give a role, fleet, platform or releases`);
  }
  const stack = input.stack ?? legacy?.stack ?? git.stack;
  return { repo: await git.role(role), folder: role === 'fleet' ? `${stack}/` : '' };
}

/**
 * `ssp:git:pull-request` (was `ssp:gitea:pull-request`, still accepted): opens a pull request
 * with one or more files in a repository by role (fleet, platform, releases) or in an
 * application's own repository, on whichever Git host it is (ADR-015). Every template of the
 * portal ends here: nothing is applied until someone reviews and merges.
 */
export function gitPullRequestAction(git: () => GitClient, hub: () => HubClient, id = 'ssp:git:pull-request') {
  return createTemplateAction({
    id,
    description: 'Opens a pull request with files in one of SSP\'s repositories (by role) or in an application\'s repository, on its Git host.',
    schema: {
      input: {
        repository: z => z.string().optional().describe('Repository role: fleet (this stack\'s folder), platform or releases'),
        repo: z => z.string().optional().describe('Before ADR-015: fleet-np, fleet-pr, platform or releases-pr (use repository)'),
        stack: z => z.string().optional().describe('For fleet: the stack\'s folder (np, pr). Default: this hub\'s stack'),
        application: z => z.string().optional().describe('Instead of repository: the application (name or system entity ref) whose repository gets the pull request'),
        path: z => z.string().optional().describe('File path in the repository, or in the stack\'s folder for fleet (one file)'),
        content: z => z.string().optional().describe('File content (one file)'),
        files: z => z.array(z.object({ path: z.string(), content: z.string() })).optional().describe('Several files'),
        edits: z => z.array(z.object({ path: z.string(), set: z.record(z.string(), z.any()) })).optional().describe('Changes to existing YAML files: dotted path to value, for example {spec.accepted: true}'),
        kustomize: z => z.boolean().optional().describe('Also list each file in its folder\'s kustomization.yaml'),
        branch: z => z.string().describe('New branch'),
        title: z => z.string().describe('Pull request title'),
        description: z => z.string().optional().describe('Pull request description'),
      },
      output: {
        remoteUrl: z => z.string().describe('URL of the pull request'),
        pullRequestNumber: z => z.number(),
      },
    },
    async handler(ctx) {
      const { repo, folder } = await target(git(), hub(), ctx.input);
      const files = [...(ctx.input.files ?? [])];
      if (ctx.input.path) {
        files.push({ path: ctx.input.path, content: ctx.input.content ?? '' });
      }
      if (files.length === 0 && !ctx.input.edits?.length) {
        throw new Error('give path and content, files, or edits');
      }
      const inFolder = (p: string) => folder + p.replace(/^\//, '');
      const pr = await git().pullRequest({
        repo,
        branch: ctx.input.branch,
        files: [
          ...changes(files.map(f => ({ ...f, path: inFolder(f.path) })), ctx.input.kustomize ?? false),
          ...edits((ctx.input.edits ?? []).map(e => ({ ...e, path: inFolder(e.path) }))),
        ],
        title: ctx.input.title,
        body: ctx.input.description ?? '',
      });
      ctx.logger.info(`opened pull request #${pr.number} in ${repo.host}/${repo.name}: ${pr.url}`);
      ctx.output('remoteUrl', pr.url);
      ctx.output('pullRequestNumber', pr.number);
    },
  });
}

export const scaffolderModuleSsp = createBackendModule({
  pluginId: 'scaffolder',
  moduleId: 'ssp-git',
  register(env) {
    env.registerInit({
      deps: { scaffolder: scaffolderActionsExtensionPoint, config: coreServices.rootConfig },
      async init({ scaffolder, config }) {
        let hub: HubClient | undefined;
        let git: GitClient | undefined;
        const hubOf = () => (hub ??= new HubClient({ context: config.getOptionalString('ssp.kubeconfigContext'), impersonateUsers: false }));
        const gitOf = () => (git ??= new GitClient(hubOf(), config.getOptionalString('ssp.stack') ?? 'np', process.env.SSP_MODULES_DIRECT === 'true'));
        scaffolder.addActions(
          gitPullRequestAction(gitOf, hubOf),
          // Module forms written before ADR-015.
          gitPullRequestAction(gitOf, hubOf, 'ssp:gitea:pull-request'),
        );
      },
    });
  },
});
