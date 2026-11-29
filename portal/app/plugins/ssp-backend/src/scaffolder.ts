import { coreServices, createBackendModule } from '@backstage/backend-plugin-api';
import { createTemplateAction, scaffolderActionsExtensionPoint } from '@backstage/plugin-scaffolder-node';
import { FileChange, GiteaClient } from './gitea';
import { HubClient } from './hub';
import { withResource } from './platform';
import { repoName } from './promotion';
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

/**
 * `ssp:gitea:pull-request`: opens a pull request in the SSP Gitea with one or more files, in a
 * named repository (fleet-np, platform) or in an application's own repository. Every template of
 * the portal ends here: nothing is applied until someone reviews and merges.
 */
export function giteaPullRequestAction(gitea: () => GiteaClient, hub: () => HubClient) {
  return createTemplateAction({
    id: 'ssp:gitea:pull-request',
    description: 'Opens a pull request with files in a repository of the SSP Gitea, or in an application\'s repository.',
    schema: {
      input: {
        repo: z => z.string().optional().describe('Repository in the SSP organisation, for example fleet-np'),
        application: z => z.string().optional().describe('Instead of repo: the application (name or system entity ref) whose repository gets the pull request'),
        path: z => z.string().optional().describe('File path in the repository (one file)'),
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
      let repo = ctx.input.repo;
      if (!repo && ctx.input.application) {
        const app = applicationName(ctx.input.application);
        const a = await hub().getApplication(app);
        const url = a?.spec?.repository?.url;
        if (!url) {
          throw new Error(`application ${app} has no repository (spec.repository)`);
        }
        repo = repoName(url);
      }
      if (!repo) {
        throw new Error('give repo or application');
      }
      const files = [...(ctx.input.files ?? [])];
      if (ctx.input.path) {
        files.push({ path: ctx.input.path, content: ctx.input.content ?? '' });
      }
      if (files.length === 0 && !ctx.input.edits?.length) {
        throw new Error('give path and content, files, or edits');
      }
      const pr = await gitea().pullRequest({
        repo,
        branch: ctx.input.branch,
        files: [...changes(files, ctx.input.kustomize ?? false), ...edits(ctx.input.edits ?? [])],
        title: ctx.input.title,
        body: ctx.input.description ?? '',
      });
      ctx.logger.info(`opened pull request #${pr.number} in ${repo}: ${pr.url}`);
      ctx.output('remoteUrl', pr.url);
      ctx.output('pullRequestNumber', pr.number);
    },
  });
}

export function giteaFromConfig(config: { getString(k: string): string; getOptionalString(k: string): string | undefined }): GiteaClient {
  return new GiteaClient({
    baseUrl: config.getString('ssp.gitea.baseUrl'),
    org: config.getOptionalString('ssp.gitea.org') ?? 'ssp',
    token: config.getString('ssp.gitea.token'),
    publicUrl: config.getOptionalString('ssp.gitea.publicUrl') || undefined,
  });
}

export const scaffolderModuleSsp = createBackendModule({
  pluginId: 'scaffolder',
  moduleId: 'ssp-gitea',
  register(env) {
    env.registerInit({
      deps: { scaffolder: scaffolderActionsExtensionPoint, config: coreServices.rootConfig },
      async init({ scaffolder, config }) {
        let hub: HubClient | undefined;
        scaffolder.addActions(
          giteaPullRequestAction(
            () => giteaFromConfig(config),
            () => (hub ??= new HubClient({ context: config.getOptionalString('ssp.kubeconfigContext'), impersonateUsers: false })),
          ),
        );
      },
    });
  },
});
