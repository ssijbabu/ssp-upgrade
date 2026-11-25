// The progressive-delivery module's coded view (ADR-014): the Traffic tab, a canary editor that
// declarative views cannot express. Plain ES module: React and the portal's design system come from
// the portal (window.__sspShared), so nothing is bundled twice. Source of truth for this file:
// modules/progressive-delivery/package/portal/bundle/bundle.js (no build step).
const { React, ui } = window.__sspShared;
const h = React.createElement;

function TrafficTab({ ctx, call }) {
  const [rows, setRows] = React.useState();
  const [error, setError] = React.useState();
  const [draft, setDraft] = React.useState({});
  const [message, setMessage] = React.useState();
  // Relative to the module API (its base path /delivery/v1 is added by the portal).
  const base = `/applications/${ctx.application}/components/${ctx.component}`;
  const load = React.useCallback(() => {
    call('GET', `${base}/rollouts`).then(setRows, setError);
  }, [base, call]);
  React.useEffect(() => {
    load();
    const t = setInterval(load, 15000);
    return () => clearInterval(t);
  }, [load]);
  const propose = async (env, end) => {
    const d = draft[env] || {};
    try {
      const body = end ? { environment: env } : { environment: env, canaryRelease: d.release, canaryWeight: Number(d.weight || 10) };
      const res = await call('POST', `${base}/traffic`, body);
      setMessage(h(ui.Callout, { tone: 'ok', title: 'Pull request opened' }, h(ui.Link, { to: res.pullRequest }, res.pullRequest)));
    } catch (e) {
      setMessage(h(ui.Callout, { tone: 'error' }, String(e.message || e)));
    }
  };
  if (error) return h(ui.ResponseErrorPanel, { error });
  if (!rows) return h(ui.Progress);
  return h('div', null,
    message,
    h(ui.Table, {
      title: 'Canaries',
      options: { paging: false, search: false },
      data: rows,
      columns: [
        { title: 'Environment', field: 'environment' },
        { title: 'Runs', render: r => h('code', null, r.release || '') },
        { title: 'Canary', render: r => r.canaryRelease ? h('span', null, h('code', null, r.canaryRelease), ` · ${r.canaryWeight} %`) : h('span', { className: 'ssp-muted' }, 'none') },
        {
          title: 'Change',
          render: r => h('span', { className: 'ssp-row', style: { gap: 6 } },
            h('input', { className: 'ssp-input', placeholder: 'canary release', defaultValue: r.canaryRelease || '',
              onChange: e => setDraft({ ...draft, [r.environment]: { ...(draft[r.environment] || {}), release: e.target.value } }) }),
            h('input', { className: 'ssp-input', type: 'range', min: 0, max: 100, step: 5, defaultValue: r.canaryWeight || 10,
              onChange: e => setDraft({ ...draft, [r.environment]: { ...(draft[r.environment] || {}), weight: e.target.value } }) }),
            h(ui.Button, { small: true, primary: true, onClick: () => propose(r.environment, false) }, 'Propose'),
            r.canaryRelease ? h(ui.Button, { small: true, onClick: () => propose(r.environment, true) }, 'End canary') : null),
        },
      ],
    }),
    h('p', { className: 'ssp-muted ssp-small' }, 'Each change is a pull request to the application’s repository; the canary takes its share of the gateway traffic once it is merged.'));
}

export default {
  views: {
    'component.tab@v1': { title: 'Traffic', path: 'traffic', order: 45, component: TrafficTab },
  },
};
