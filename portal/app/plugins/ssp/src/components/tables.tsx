import { Link, StatusBadge, Table, TableColumn, Tone } from '../ui';
import { BindingRow, BuildRow, Incident } from '../api';
import { PhaseChip } from './PhaseChip';
import { age, buildPhase } from './common';

const empty = (text: string) => text;

/** An alert's severity in its own words, coloured: critical red, warning amber, info blue. */
const severityTone: Record<string, Tone> = { critical: 'error', error: 'error', warning: 'warn', info: 'info' };
export const Severity = ({ severity }: { severity?: string }) => {
  const s = (severity ?? 'unknown').toLowerCase();
  return <StatusBadge tone={severityTone[s] ?? 'neutral'} label={s.charAt(0).toUpperCase() + s.slice(1)} />;
};

/** Incidents (alerts that opened an incident on a binding), newest first. */
export const IncidentsTable = ({ items, loading, title = 'Incidents', showApplication = true }: {
  items: Incident[]; loading?: boolean; title?: string; showApplication?: boolean;
}) => {
  const columns: TableColumn<Incident>[] = [
    { title: 'Severity', render: i => <Severity severity={i.severity} />, width: '120px' },
    { title: 'Alert', render: i => <strong>{i.alert}</strong> },
    { title: 'Summary', field: 'summary' },
    ...(showApplication ? [{ title: 'Application', render: (i: Incident) => <Link to={`/ssp/applications/${i.application}`}>{i.application}</Link> }] : []),
    { title: 'Binding', field: 'binding' },
    { title: 'Count', field: 'count', width: '80px' },
    { title: 'Last seen', render: i => `${age(i.lastSeen)} ago` },
  ];
  return (
    <Table<Incident>
      title={title}
      isLoading={loading}
      options={{ paging: items.length > 20, pageSize: 20, search: true }}
      emptyContent={empty('No incidents. Environments whose alerting policy turns incidents on open one per firing alert of a component.')}
      columns={columns}
      data={items}
    />
  );
};

/** Build runs, newest first, linking to the component's Build tab. */
export const BuildsTable = ({ items, loading, title = 'Builds', onSelect }: {
  items: BuildRow[]; loading?: boolean; title?: string; onSelect?: (b: BuildRow) => void;
}) => (
  <Table<BuildRow>
    title={title}
    isLoading={loading}
    options={{ paging: items.length > 20, pageSize: 20, search: false }}
    emptyContent={empty('No builds yet: components with build settings (extensions.build) build on every push to their repository.')}
    onRowClick={onSelect ? (_e, b) => b && onSelect(b) : undefined}
    columns={[
      { title: 'Status', render: b => <PhaseChip phase={buildPhase(b.phase)} />, width: '140px' },
      { title: 'Component', render: b => <Link to={`/ssp/applications/${b.application}/components/${b.component}/build`}>{b.component}</Link> },
      { title: 'Application', render: b => <Link to={`/ssp/applications/${b.application}`}>{b.application}</Link> },
      { title: 'Commit', render: b => <code>{b.revision.substring(0, 12)}</code> },
      { title: 'Build', field: 'name' },
      { title: 'Started', render: b => `${age(b.started)} ago` },
      { title: 'Message', render: b => b.message ?? '' },
    ]}
    data={items}
  />
);

/** Release bindings as rows: what runs where, and why it is not Ready. */
export const BindingsTable = ({ items, loading, title }: { items: BindingRow[]; loading?: boolean; title: string }) => (
  <Table<BindingRow>
    title={title}
    isLoading={loading}
    options={{ paging: items.length > 25, pageSize: 25, search: true }}
    emptyContent={empty('Nothing here.')}
    columns={[
      { title: 'State', render: r => <PhaseChip phase={r.state} />, width: '160px' },
      { title: 'Component', render: r => <Link to={`/ssp/applications/${r.application}/components/${r.component}`}>{r.component}</Link> },
      { title: 'Application', render: r => <Link to={`/ssp/applications/${r.application}`}>{r.application}</Link> },
      { title: 'Environment', field: 'environment' },
      { title: 'Release', render: r => (r.pendingRelease ? `${r.release ?? 'none'} → ${r.pendingRelease}` : r.release ?? '') },
      { title: 'Clusters', render: r => r.clusters.map(c => `${c.name}: ${c.state ?? '?'}`).join(', ') },
      { title: 'Detail', field: 'message' },
    ]}
    data={items}
  />
);
