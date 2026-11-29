// Creating things: the template gallery, a template as a step-by-step form, and the run that
// opens the pull request. All in the portal's style; the scaffolder backend does the work.
import { useEffect, useMemo, useState } from 'react';
import { useLive } from '../live';
import { useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useAsync } from 'react-use';
import { useApi } from '@backstage/core-plugin-api';
import { catalogApiRef } from '@backstage/plugin-catalog-react';
import { scaffolderApiRef } from '@backstage/plugin-scaffolder-react';
import { Entity } from '@backstage/catalog-model';
import {
  Button, Callout, Content, EmptyState, Header, HeaderLabel, Icons, InfoCard, Link, LogViewer, Page, Progress,
  ResponseErrorPanel, Section, Segmented, StatusBadge, Table, Tile, Tiles,
} from '../ui';
import { display, fieldsOf, SchemaForm, Schema, validate, Values, withDefaults } from '../ui/form';
import { usePersona } from '../persona';
import { shortRef } from './CatalogPages';
import { age } from './common';

type Group = 'application' | 'platform';

const GROUPS: Record<Group, { title: string; text: string; tag: string }> = {
  application: { title: 'Application resources', text: 'For teams: applications, their components and resources, and clusters to run them on.', tag: 'application-resource' },
  platform: { title: 'Platform resources', text: 'For platform engineers: what teams can choose from. Merged by platform engineers.', tag: 'platform-resource' },
};

const ICON: Record<string, keyof typeof Icons> = {
  application: 'apps', component: 'box', resource: 'layers', cluster: 'cluster', environment: 'rocket', 'promotion-path': 'arrow',
  'cluster-type': 'cluster', 'component-type': 'box', trait: 'plus', 'endpoint-type': 'api', 'resource-type': 'layers',
  'build-template': 'build', 'application-type': 'apps',
};

const iconOf = (t: Entity) => {
  const n = t.metadata.name.replace(/^ssp-(create-|onboard-|request-)?/, '');
  return Icons[ICON[n] ?? ICON[(t.spec as any)?.type] ?? 'plus'];
};

const groupOf = (t: Entity): Group | undefined =>
  (Object.keys(GROUPS) as Group[]).find(g => (t.metadata.tags ?? []).includes(GROUPS[g].tag));

const formPath = (t: Entity) => `/ssp/create/${t.metadata.namespace ?? 'default'}/${t.metadata.name}`;

/** Where the template's pull request goes, from its description ("Opens a pull request to ..."). */
const target = (t: Entity) => /pull request to (the )?([^.]+)/i.exec(t.metadata.description ?? '')?.[2];

const useTemplates = () => {
  const catalog = useApi(catalogApiRef);
  return useLive(async () => (await catalog.getEntities({ filter: { kind: 'Template' } })).items, [catalog]);
};

const TemplateTile = ({ t }: { t: Entity }) => (
  <Tile
    to={formPath(t)}
    icon={iconOf(t)}
    title={t.metadata.title ?? t.metadata.name}
    text={(t.metadata.description ?? '').replace(/\s*Opens a pull request.*$/i, '')}
    meta={target(t) ? <>Pull request to {target(t)}</> : shortRef((t.spec as any)?.owner)}
    action={<>Start →</>}
  />
);

/** The templates of one group (home pages). */
export const TemplateCards = ({ group }: { group: Group }) => {
  const templates = useTemplates();
  if (templates.loading) return <Progress />;
  return (
    <Tiles>
      {(templates.value ?? []).filter(t => groupOf(t) === group).map(t => <TemplateTile key={t.metadata.name} t={t} />)}
    </Tiles>
  );
};

function taskPhase(status?: string): string {
  switch (status) {
    case 'completed':
      return 'Succeeded';
    case 'failed':
      return 'Failed';
    case 'cancelled':
      return 'Undeploy';
    case 'processing':
      return 'Running';
    default:
      return 'Pending';
  }
}

/** Every template, grouped, with a search; the persona's group first. */
export const CreatePage = () => {
  const persona = usePersona();
  const templates = useTemplates();
  const scaffolder = useApi(scaffolderApiRef);
  const runs = useLive(async () => {
    try {
      return (await scaffolder.listTasks?.({ filterByOwnership: 'owned', limit: 8 } as any))?.tasks ?? [];
    } catch {
      return [];
    }
  }, [scaffolder]);
  const [filter, setFilter] = useState<'all' | Group>('all');
  const [q, setQ] = useState('');
  const order: Group[] = persona === 'platform-engineer' ? ['platform', 'application'] : ['application', 'platform'];
  const match = (t: Entity) =>
    !q || `${t.metadata.title ?? ''} ${t.metadata.name} ${t.metadata.description ?? ''}`.toLowerCase().includes(q.toLowerCase());
  const all = (templates.value ?? []).filter(match);
  const other = all.filter(t => !groupOf(t));
  return (
    <Page>
      <Header title="Create" subtitle="Every template opens a pull request; nothing changes until it is reviewed and merged." />
      <Content>
        <div className="ssp-row" style={{ justifyContent: 'space-between' }}>
          <Segmented
            label="Group"
            value={filter}
            onChange={setFilter}
            options={[
              { value: 'all' as const, label: 'All', count: templates.value?.length },
              ...order.map(g => ({ value: g, label: GROUPS[g].title, count: templates.value?.filter(t => groupOf(t) === g).length })),
            ]}
          />
          <label className="ssp-search">
            {Icons.search}
            <input className="ssp-input" placeholder="Search templates" value={q} onChange={e => setQ(e.target.value)} aria-label="Search templates" />
          </label>
        </div>
        {templates.loading && <Progress />}
        {templates.error && <ResponseErrorPanel error={templates.error} />}
        {order
          .filter(g => filter === 'all' || filter === g)
          .map(g => {
            const items = all.filter(t => groupOf(t) === g);
            return items.length ? (
              <Section key={g} title={GROUPS[g].title} description={GROUPS[g].text}>
                <Tiles>{items.map(t => <TemplateTile key={t.metadata.name} t={t} />)}</Tiles>
              </Section>
            ) : null;
          })}
        {filter === 'all' && other.length > 0 && (
          <Section title="Other templates">
            <Tiles>{other.map(t => <TemplateTile key={t.metadata.name} t={t} />)}</Tiles>
          </Section>
        )}
        {!templates.loading && templates.value && all.length === 0 && <EmptyState title="No templates match">Try another search.</EmptyState>}
        {(runs.value ?? []).length > 0 && (
          <Table<any>
            title="Your recent requests"
            columns={[
              { title: 'Status', render: r => <StatusBadge phase={taskPhase(r.status)} /> },
              { title: 'Template', render: r => <Link to={`/ssp/tasks/${r.id}`}>{r.spec?.templateInfo?.entity?.metadata?.title ?? r.spec?.templateInfo?.entityRef ?? r.id}</Link> },
              { title: 'Started', render: r => `${age(r.createdAt)} ago` },
            ]}
            data={runs.value ?? []}
          />
        )}
      </Content>
    </Page>
  );
};

/* ---------- The form ---------- */

const REVIEW = -1;

/** A template as a step-by-step form, then a review, then the run. */
export const TemplateFormPage = () => {
  const { namespace = 'default', name = '' } = useParams();
  const [search] = useSearchParams();
  const navigate = useNavigate();
  const scaffolder = useApi(scaffolderApiRef);
  const ref = `template:${namespace}/${name}`;
  const schema = useAsync(() => scaffolder.getTemplateParameterSchema(ref), [scaffolder, ref]);
  const steps = (schema.value?.steps ?? []) as unknown as { title: string; description?: string; schema: Schema }[];
  const [step, setStep] = useState(0);
  const [values, setValues] = useState<Values>(() => {
    try {
      return JSON.parse(search.get('formData') ?? '{}');
    } catch {
      return {};
    }
  });
  const [shown, setShown] = useState<Set<number>>(new Set());
  const [running, setRunning] = useState<string>();

  // Defaults of every step, once the schema is known (prefilled values win).
  useEffect(() => {
    if (steps.length) setValues(v => steps.reduce((acc, s) => withDefaults(s.schema, acc), v));
  }, [schema.value]); // eslint-disable-line react-hooks/exhaustive-deps

  const errorsOf = (i: number) => (steps[i] ? validate(steps[i].schema, values) : {});
  const onReview = step === REVIEW;
  const next = () => {
    setShown(s => new Set(s).add(step));
    if (Object.keys(errorsOf(step)).length) return;
    setStep(step + 1 < steps.length ? step + 1 : REVIEW);
  };
  const create = async () => {
    setRunning('');
    try {
      const { taskId } = await scaffolder.scaffold({ templateRef: ref, values });
      navigate(`/ssp/tasks/${taskId}`);
    } catch (e: any) {
      setRunning(e.message);
    }
  };

  const title = schema.value?.title ?? name;
  return (
    <Page>
      <Header
        title={title}
        type="Template"
        subtitle={schema.value?.description?.trim()}
        crumbs={[{ label: 'Create', to: '/ssp/create' }, { label: title }]}
      />
      <Content>
        {schema.loading && <Progress />}
        {schema.error && <ResponseErrorPanel error={schema.error} />}
        {steps.length > 0 && (
          <div className="ssp-wizard">
            <ol className="ssp-steps" aria-label="Steps">
              {[...steps.map(s => s.title), 'Review'].map((t, i) => {
                const idx = i === steps.length ? REVIEW : i;
                const current = idx === step;
                const done = onReview ? idx !== REVIEW : i < step;
                const reachable = done || current;
                return (
                  <li key={`${i}-${t}`} className={`ssp-step${current ? ' is-current' : ''}${done && !current ? ' is-done' : ''}`}>
                    <button type="button" className="ssp-step-btn" disabled={!reachable} onClick={() => reachable && setStep(idx)}>
                      <span className="ssp-step-dot">{done && !current ? Icons.check : i + 1}</span>
                      <span className="ssp-step-text">
                        <div className="ssp-step-title">{t}</div>
                        {idx !== REVIEW && steps[i].description && <div className="ssp-step-sub">{steps[i].description}</div>}
                      </span>
                    </button>
                  </li>
                );
              })}
            </ol>
            <div className="ssp-panel">
              <div className="ssp-panel-head">
                <div className="ssp-panel-title">
                  <h3>{onReview ? 'Review' : steps[step].title}</h3>
                  <p>{onReview ? 'Check the values. Creating opens a pull request; nothing changes until it is merged.' : `Step ${step + 1} of ${steps.length}`}</p>
                </div>
              </div>
              <div className="ssp-panel-body" style={{ padding: '20px 22px' }}>
                {onReview ? (
                  <dl className="ssp-review">
                    {steps.map((s, i) => {
                      const { properties } = fieldsOf(s.schema, values);
                      return [
                        <div key={`g${i}`} className="ssp-review-group">
                          {s.title}
                          <button type="button" className="ssp-link-btn" style={{ marginLeft: 10, textTransform: 'none', letterSpacing: 0 }} onClick={() => setStep(i)}>
                            Edit
                          </button>
                        </div>,
                        ...Object.entries(properties).flatMap(([k, p]) => [
                          <dt key={`${k}-k`}>{p.title ?? k}</dt>,
                          <dd key={`${k}-v`}>{display(p, values[k])}</dd>,
                        ]),
                      ];
                    })}
                  </dl>
                ) : (
                  <SchemaForm schema={steps[step].schema} values={values} onChange={setValues} errors={shown.has(step) ? errorsOf(step) : {}} />
                )}
                {running && <div style={{ marginTop: 16 }}><Callout tone="error" title="Could not start">{running}</Callout></div>}
              </div>
              <div className="ssp-wizard-foot">
                <Button disabled={step === 0} onClick={() => setStep(onReview ? steps.length - 1 : step - 1)}>
                  Back
                </Button>
                {onReview ? (
                  <Button primary icon={Icons.git} disabled={running === ''} onClick={create}>
                    {running === '' ? 'Starting…' : 'Create pull request'}
                  </Button>
                ) : (
                  <Button primary onClick={next}>
                    {step + 1 < steps.length ? 'Next' : 'Review'}
                  </Button>
                )}
              </div>
            </div>
          </div>
        )}
      </Content>
    </Page>
  );
};

/* ---------- The run ---------- */

type StepState = { status?: string };

/** One run of a template: its steps, logs and the links it produced (the pull request). */
export const TaskPage = () => {
  const { taskId = '' } = useParams();
  const scaffolder = useApi(scaffolderApiRef);
  const [task, setTask] = useState<any>();
  const [error, setError] = useState<Error>();
  const [log, setLog] = useState<string[]>([]);
  const [stepState, setStepState] = useState<Record<string, StepState>>({});
  const [output, setOutput] = useState<any>();
  const [showLog, setShowLog] = useState(false);

  useEffect(() => {
    let stop = false;
    const poll = async () => {
      try {
        const t = await scaffolder.getTask(taskId);
        if (stop) return;
        setTask(t);
        if (!['completed', 'failed', 'cancelled'].includes(t.status)) setTimeout(poll, 1500);
      } catch (e: any) {
        if (!stop) setError(e);
      }
    };
    poll();
    const sub = scaffolder.streamLogs({ taskId }).subscribe({
      next: ev => {
        const body: any = ev.body;
        if (body.message) setLog(l => [...l, `${new Date(ev.createdAt).toLocaleTimeString()}  ${body.stepId ? `[${body.stepId}] ` : ''}${body.message}`]);
        if (body.stepId && body.status) setStepState(s => ({ ...s, [body.stepId]: { status: body.status } }));
        if (ev.type === 'completion' && body.output) setOutput(body.output);
      },
      error: e => setError(e),
    });
    return () => {
      stop = true;
      sub.unsubscribe();
    };
  }, [scaffolder, taskId]);

  const steps: { id: string; name: string }[] = task?.spec?.steps ?? [];
  const status: string | undefined = task?.status;
  const done = status === 'completed';
  const failed = status === 'failed' || status === 'cancelled';
  const templateTitle = task?.spec?.templateInfo?.entity?.metadata?.title ?? 'Template';
  const links: { title?: string; url?: string }[] = (output?.links ?? []).filter((l: any) => l.url);
  const pr = links.find(l => /pull/i.test(l.title ?? ''));
  const stepsDone = useMemo(() => steps.filter(s => stepState[s.id]?.status === 'completed').length, [steps, stepState]);

  return (
    <Page>
      <Header title={templateTitle} type="Request" crumbs={[{ label: 'Create', to: '/ssp/create' }, { label: templateTitle }]}>
        <HeaderLabel label="Status" value={<StatusBadge phase={taskPhase(status)} />} />
        {task?.createdAt && <HeaderLabel label="Started" value={`${age(task.createdAt)} ago`} />}
        {task?.spec?.user?.ref && <HeaderLabel label="By" value={shortRef(task.spec.user.ref, 'user')} />}
        {pr?.url && <Button primary to={pr.url} icon={Icons.git}>Open pull request</Button>}
      </Header>
      <Content>
        {error && <ResponseErrorPanel error={error} />}
        {!task && !error && <Progress />}
        {done && (
          <Callout tone="ok" title={pr ? 'Pull request opened' : 'Done'}>
            {pr ? 'Nothing changes until it is reviewed and merged. Requests shows it until it is Ready.' : 'The template ran successfully.'}
          </Callout>
        )}
        {failed && <Callout tone="error" title={status === 'cancelled' ? 'Cancelled' : 'Failed'}>A step failed: its log says why.</Callout>}
        {task && (
          <div className="ssp-wizard">
            <ol className="ssp-steps" aria-label="Steps">
              {steps.map((s, i) => {
                const st = stepState[s.id]?.status ?? (done ? 'completed' : undefined);
                const cls = st === 'completed' ? ' is-done' : st === 'failed' ? ' is-failed' : st === 'processing' ? ' is-running is-current' : '';
                return (
                  <li key={s.id} className={`ssp-step${cls}`}>
                    <span className="ssp-step-dot">{st === 'completed' ? Icons.check : st === 'failed' ? Icons.x : i + 1}</span>
                    <span className="ssp-step-text">
                      <div className="ssp-step-title">{s.name}</div>
                      <div className="ssp-step-sub">{st === 'processing' ? 'Running…' : st === 'skipped' ? 'Skipped' : st === 'completed' ? 'Done' : st === 'failed' ? 'Failed' : 'Waiting'}</div>
                    </span>
                  </li>
                );
              })}
            </ol>
            <div className="ssp-stack">
              <InfoCard title="Result" subheader={`${done ? steps.length : stepsDone} of ${steps.length} steps done`}>
                {links.length ? (
                  <div className="ssp-row">
                    {links.map(l => (
                      <Button key={l.url} to={l.url!} primary={l === pr} icon={l === pr ? Icons.git : Icons.arrow}>
                        {l.title ?? l.url}
                      </Button>
                    ))}
                  </div>
                ) : (
                  <span className="ssp-muted ssp-small">{done || failed ? 'No links.' : 'Links appear here when the run finishes.'}</span>
                )}
              </InfoCard>
              <InfoCard title="Log" action={<Button small onClick={() => setShowLog(s => !s)}>{showLog ? 'Hide' : 'Show'}</Button>}>
                {showLog ? (
                  <div style={{ height: 360 }}>
                    <LogViewer text={log.join('\n') || 'No output yet.'} />
                  </div>
                ) : (
                  <span className="ssp-muted ssp-small">{log.length} lines</span>
                )}
              </InfoCard>
              <div className="ssp-row">
                <Button to="/ssp/create">Create something else</Button>
                <Button to="/ssp/requests">Requests</Button>
              </div>
            </div>
          </div>
        )}
      </Content>
    </Page>
  );
};
