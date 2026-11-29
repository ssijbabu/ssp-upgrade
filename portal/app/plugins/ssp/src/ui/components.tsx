// The SSP portal's building blocks. The page-level ones keep the props of the Backstage components
// they replace (Page, Header, Content, TabbedLayout, InfoCard, Table, ...), so pages only change
// their imports; the look is entirely the portal's own (styles.ts).
import {
  Children,
  CSSProperties,
  isValidElement,
  ReactElement,
  ReactNode,
  useEffect,
  useInsertionEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { Link as RouterLink, useLocation, useResolvedPath } from 'react-router-dom';
import { css } from './styles';
import { NOTICE_EVENT, usePushed } from '../live';

const STYLE_ID = 'ssp-design-system';

/** Injects the design system's stylesheet once. */
export const SspStyles = () => {
  useInsertionEffect(() => {
    if (typeof document === 'undefined') return;
    let el = document.getElementById(STYLE_ID) as HTMLStyleElement | null;
    if (!el) {
      el = document.createElement('style');
      el.id = STYLE_ID;
      document.head.appendChild(el);
    }
    if (el.textContent !== css) el.textContent = css;
  }, []);
  return null;
};

const cx = (...c: (string | false | undefined | null)[]) => c.filter(Boolean).join(' ');

/* ---------- Links and buttons ---------- */

const external = (to: string) => /^[a-z]+:\/\//i.test(to) || to.startsWith('mailto:');

/** A link: in-app paths through the router, other URLs in a new tab. */
export const Link = ({ to, children, className, style, title }: {
  to: string; children?: ReactNode; className?: string; style?: CSSProperties; title?: string;
}) =>
  external(to) ? (
    <a href={to} target="_blank" rel="noopener noreferrer" className={className} style={style} title={title}>
      {children}
    </a>
  ) : (
    <RouterLink to={to} className={className} style={style} title={title}>
      {children}
    </RouterLink>
  );

type ButtonProps = {
  children?: ReactNode;
  primary?: boolean;
  small?: boolean;
  icon?: ReactNode;
  disabled?: boolean;
  title?: string;
  className?: string;
};

/** A button, or a link that looks like one (with `to`). */
export const Button = ({ to, onClick, children, primary, small, icon, disabled, title, className }: ButtonProps & {
  to?: string; onClick?: () => void;
}) => {
  const cls = cx('ssp-btn', primary && 'is-primary', small && 'is-sm', className);
  if (to && !disabled) {
    return (
      <Link to={to} className={cls} title={title}>
        {icon}
        {children}
      </Link>
    );
  }
  return (
    <button type="button" className={cls} onClick={onClick} disabled={disabled} title={title}>
      {icon}
      {children}
    </button>
  );
};

/* ---------- Icons (inline, so the portal needs no icon font) ---------- */

const svg = (d: ReactNode, vb = '0 0 24 24') => (
  <svg viewBox={vb} fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    {d}
  </svg>
);

export const Icons = {
  home: svg(<><path d="M3 10.5 12 3l9 7.5" /><path d="M5 9.5V20h14V9.5" /><path d="M10 20v-6h4v6" /></>),
  apps: svg(<><rect x="3.5" y="3.5" width="7" height="7" rx="1.5" /><rect x="13.5" y="3.5" width="7" height="7" rx="1.5" /><rect x="3.5" y="13.5" width="7" height="7" rx="1.5" /><rect x="13.5" y="13.5" width="7" height="7" rx="1.5" /></>),
  build: svg(<><path d="M14.5 6.5a4 4 0 0 0-5.2 5.2L4 17v3h3l5.3-5.3a4 4 0 0 0 5.2-5.2l-2.6 2.6-2.4-.6-.6-2.4z" /></>),
  incident: svg(<><path d="M12 3.5 2.5 20h19z" /><path d="M12 10v4.5" /><path d="M12 17.5h.01" /></>),
  plus: svg(<><circle cx="12" cy="12" r="8.5" /><path d="M12 8v8M8 12h8" /></>),
  request: svg(<><path d="M8 4h8l1 2h2v14H5V6h2z" /><path d="M9 11h6M9 15h4" /></>),
  layers: svg(<><path d="m12 3 9 5-9 5-9-5z" /><path d="m3 13 9 5 9-5" /></>),
  cluster: svg(<><circle cx="12" cy="5" r="2.2" /><circle cx="5" cy="17" r="2.2" /><circle cx="19" cy="17" r="2.2" /><path d="M11 7 6 15M13 7l5 8M7.2 17h9.6" /></>),
  shield: svg(<><path d="M12 3 4.5 6v5.5c0 4.5 3.2 8.2 7.5 9.5 4.3-1.3 7.5-5 7.5-9.5V6z" /><path d="m9 12 2 2 4-4" /></>),
  pulse: svg(<><path d="M3 12h4l2.5-6 5 12 2.5-6h4" /></>),
  catalog: svg(<><path d="M4 5.5A1.5 1.5 0 0 1 5.5 4H11v16H5.5A1.5 1.5 0 0 1 4 18.5z" /><path d="M13 4h5.5A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5H13z" /></>),
  docs: svg(<><path d="M7 3h7l5 5v13H7z" /><path d="M14 3v5h5" /><path d="M10 13h6M10 17h6" /></>),
  api: svg(<><path d="m8 7-5 5 5 5M16 7l5 5-5 5M13.5 5l-3 14" /></>),
  search: svg(<><circle cx="11" cy="11" r="6.5" /><path d="m20 20-4.2-4.2" /></>),
  settings: svg(<><circle cx="12" cy="12" r="3" /><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z" /></>),
  bell: svg(<><path d="M6 16V11a6 6 0 1 1 12 0v5l1.5 2h-15z" /><path d="M10 20.5a2 2 0 0 0 4 0" /></>),
  sun: svg(<><circle cx="12" cy="12" r="4" /><path d="M12 2.5v2M12 19.5v2M4.6 4.6 6 6M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4 6 18M18 6l1.4-1.4" /></>),
  moon: svg(<><path d="M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z" /></>),
  refresh: svg(<><path d="M20 11a8 8 0 0 0-14.6-4.5L4 8" /><path d="M4 4v4h4" /><path d="M4 13a8 8 0 0 0 14.6 4.5L20 16" /><path d="M20 20v-4h-4" /></>),
  info: svg(<><circle cx="12" cy="12" r="9" /><path d="M12 11v5" /><path d="M12 7.5h.01" /></>),
  warn: svg(<><path d="M12 3.5 2.5 20h19z" /><path d="M12 10v4.5" /><path d="M12 17.5h.01" /></>),
  error: svg(<><circle cx="12" cy="12" r="9" /><path d="m9 9 6 6M15 9l-6 6" /></>),
  ok: svg(<><circle cx="12" cy="12" r="9" /><path d="m8 12.5 2.5 2.5L16 9.5" /></>),
  copy: svg(<><rect x="8" y="8" width="12" height="12" rx="2" /><path d="M16 8V5.5A1.5 1.5 0 0 0 14.5 4h-9A1.5 1.5 0 0 0 4 5.5v9A1.5 1.5 0 0 0 5.5 16H8" /></>),
  arrow: svg(<><path d="M5 12h14M13 6l6 6-6 6" /></>),
  git: svg(<><circle cx="6" cy="6" r="2.2" /><circle cx="6" cy="18" r="2.2" /><circle cx="18" cy="9" r="2.2" /><path d="M6 8.2v7.6M18 11.2c0 3-3 3.8-6 4.3-2 .3-3.3.9-4.3 2" /></>),
  rocket: svg(<><path d="M14 4c3.5 0 6 2.5 6 6-2 3-5 5.5-8.5 7L8 13.5C9.5 10 12 6 14 4z" /><path d="M9.5 14.5 6 18M8 13.5l-3-.5 2.5-3H11M10.5 16l.5 3 3-2.5V13" /><circle cx="15" cy="9" r="1.5" /></>),
  filter: svg(<><path d="M4 5h16l-6 7.5V19l-4 1.5v-8z" /></>),
  check: svg(<><path d="m5 12.5 4.5 4.5L19 7.5" /></>),
  x: svg(<><path d="m6 6 12 12M18 6 6 18" /></>),
  undo: svg(<><path d="M9 14 4 9l5-5" /><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11" /></>),
  download: svg(<><path d="M12 4v12M7 11l5 5 5-5" /><path d="M4 16v3.5A1.5 1.5 0 0 0 5.5 21h13a1.5 1.5 0 0 0 1.5-1.5V16" /></>),
  upload: svg(<><path d="M12 16V4M7 9l5-5 5 5" /><path d="M4 16v3.5A1.5 1.5 0 0 0 5.5 21h13a1.5 1.5 0 0 0 1.5-1.5V16" /></>),
  user: svg(<><circle cx="12" cy="8" r="4" /><path d="M4 21a8 8 0 0 1 16 0" /></>),
  users: svg(<><circle cx="9" cy="8" r="3.5" /><path d="M2.5 20a6.5 6.5 0 0 1 13 0" /><path d="M16 4.5a3.5 3.5 0 0 1 0 7M18 14a6.5 6.5 0 0 1 3.5 6" /></>),
  link: svg(<><path d="M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4L11.5 6" /><path d="M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1.5-1.5" /></>),
  box: svg(<><path d="m12 3 8 4.5v9L12 21l-8-4.5v-9z" /><path d="m4 7.5 8 4.5 8-4.5M12 12v9" /></>),
};

/* ---------- Status ---------- */

export type Tone = 'ok' | 'warn' | 'error' | 'info' | 'neutral';

const TONES: Record<string, Tone> = {
  Ready: 'ok', Available: 'ok', Succeeded: 'ok', Active: 'ok', True: 'ok',
  Registering: 'info', Provisioning: 'info', Onboarding: 'info', Progressing: 'info', Running: 'info', Delivering: 'info',
  WaitingForRebuild: 'info', PullRequestOpen: 'info',
  Failed: 'error', Error: 'error', Degraded: 'error', NotApplied: 'error', RebuildFailed: 'error', RenderFailed: 'error', False: 'error',
  Unknown: 'warn', OutsideChangeWindow: 'warn',
  Deleting: 'neutral', Undeploy: 'neutral', NotDeployed: 'neutral', Pending: 'neutral',
};

const LABELS: Record<string, string> = {
  PullRequestOpen: 'Pull request open',
  OutsideChangeWindow: 'Outside change window',
  WaitingForRebuild: 'Waiting for rebuild',
  RebuildFailed: 'Rebuild failed',
  RenderFailed: 'Render failed',
  NotApplied: 'Not applied',
  NotDeployed: 'Not deployed',
  Undeploy: 'Undeployed',
};

export function toneOf(phase?: string): Tone {
  return TONES[phase ?? ''] ?? 'neutral';
}

/** A status as a coloured pill: green Ready, blue in progress, red failing, amber unknown. */
export const StatusBadge = ({ phase, label, tone }: { phase?: string; label?: ReactNode; tone?: Tone }) => (
  <span className={cx('ssp-badge', `is-${tone ?? toneOf(phase)}`)}>
    <span className="ssp-badge-dot" />
    {label ?? LABELS[phase ?? ''] ?? phase ?? 'Pending'}
  </span>
);

/** A small neutral label (environment names, flags). */
export const Tag = ({ children }: { children: ReactNode }) => <span className="ssp-tag">{children}</span>;

/* ---------- Page layout ---------- */

export type Crumb = { label: string; to?: string };

/** A page: the portal's background and font. `themeId` is accepted for compatibility and ignored. */
export const Page = ({ children }: { themeId?: string; children?: ReactNode }) => (
  <div className="ssp-page">
    <SspStyles />
    {children}
  </div>
);

/** A label in a page header (Team, Status, Type...). */
export const HeaderLabel = ({ label, value }: { label: string; value?: ReactNode }) => (
  <div>
    <div className="ssp-meta-label">{label}</div>
    <div className="ssp-meta-value">{value ?? '—'}</div>
  </div>
);

/**
 * A page header: breadcrumbs, title with the object's kind, subtitle, labels (HeaderLabel children)
 * and actions (any other children).
 */
export const Header = ({ title, subtitle, type, crumbs, children }: {
  title: ReactNode; subtitle?: ReactNode; type?: string; crumbs?: Crumb[]; children?: ReactNode;
}) => {
  const all = Children.toArray(children).filter(isValidElement) as ReactElement[];
  const labels = all.filter(c => c.type === HeaderLabel);
  const actions = all.filter(c => c.type !== HeaderLabel);
  return (
    <header className="ssp-header">
      <div className="ssp-header-inner">
        <div className="ssp-header-top">
          <div className="ssp-header-text">
            {crumbs && crumbs.length > 0 && (
              <nav className="ssp-crumbs" aria-label="Breadcrumb">
                {crumbs.map((c, i) => (
                  <span key={i} className="ssp-row" style={{ gap: 6 }}>
                    {c.to ? <RouterLink to={c.to}>{c.label}</RouterLink> : <span>{c.label}</span>}
                    {i < crumbs.length - 1 && <span className="ssp-crumbs-sep">/</span>}
                  </span>
                ))}
              </nav>
            )}
            <h1 className="ssp-title">
              {title}
              {type && <span className="ssp-kind">{type}</span>}
            </h1>
            {subtitle && <p className="ssp-subtitle">{subtitle}</p>}
            {labels.length > 0 && <div className="ssp-header-meta">{labels}</div>}
          </div>
          <div className="ssp-header-actions">
            <LiveStatus />
            {actions}
          </div>
        </div>
      </div>
    </header>
  );
};

/**
 * Whether the page updates as things change: "Live" while the backend pushes notices (the dot
 * blinks on each one), "Polling" when it does not and pages ask again every few seconds.
 */
export const LiveStatus = () => {
  const pushed = usePushed();
  const [blink, setBlink] = useState(0);
  useEffect(() => {
    const on = () => setBlink(n => n + 1);
    window.addEventListener(NOTICE_EVENT, on);
    return () => window.removeEventListener(NOTICE_EVENT, on);
  }, []);
  return (
    <span
      className={`ssp-live${pushed ? ' is-on' : ''}`}
      title={pushed ? 'Updates as soon as the hub or Git changes' : 'No change notices: refreshing every few seconds'}
    >
      <span key={blink} className={`ssp-live-dot${blink ? ' is-blink' : ''}`} />
      {pushed ? 'Live' : 'Polling'}
    </span>
  );
};

/** The page's content area. */
export const Content = ({ children }: { children?: ReactNode }) => (
  <div className="ssp-content">
    <div className="ssp-stack">{children}</div>
  </div>
);

/** A heading inside the content, with an optional description and actions. */
export const ContentHeader = ({ title, description, children }: { title: ReactNode; description?: ReactNode; children?: ReactNode }) => (
  <div className="ssp-section-head">
    <div>
      <h2>{title}</h2>
      {description && <p>{description}</p>}
    </div>
    {children}
  </div>
);

/** A titled section of a page. */
export const Section = ({ title, description, actions, children }: {
  title: ReactNode; description?: ReactNode; actions?: ReactNode; children?: ReactNode;
}) => (
  <section>
    <ContentHeader title={title} description={description}>{actions}</ContentHeader>
    {children}
  </section>
);

/** A 12-column grid; children are GridItems. */
export const Grid = ({ children }: { children?: ReactNode }) => <div className="ssp-grid">{children}</div>;
export const GridItem = ({ span = 12, children }: { span?: 3 | 4 | 6 | 8 | 12; children?: ReactNode }) => (
  <div className={`ssp-col-${span}`}>{children}</div>
);

type TabRouteProps = { path: string; title: string; children?: ReactNode };

const TabRoute = (_props: TabRouteProps) => null;

/**
 * Tabs under the page header, one sub-route each (`path` relative to the page's route; "/" is the
 * first tab).
 */
export const TabbedLayout = Object.assign(
  ({ children }: { children?: ReactNode }) => {
    const routes = (Children.toArray(children).filter(isValidElement) as ReactElement<TabRouteProps>[]).map(c => c.props);
    const location = useLocation();
    const base = useResolvedPath('.').pathname.replace(/\/$/, '');
    const rest = location.pathname.slice(base.length).replace(/\/$/, '') || '/';
    const active =
      routes.find(r => r.path !== '/' && (rest === r.path || rest.startsWith(`${r.path}/`))) ??
      routes.find(r => r.path === '/') ??
      routes[0];
    return (
      <>
        <div className="ssp-tabbar">
          <div className="ssp-header-inner" style={{ paddingTop: 0 }}>
            <nav className="ssp-tabs" aria-label="Sections">
              {routes.map(r => (
                <RouterLink
                  key={r.path}
                  to={r.path === '/' ? base : `${base}${r.path}`}
                  className={cx('ssp-tab', r === active && 'is-active')}
                  aria-current={r === active ? 'page' : undefined}
                >
                  {r.title}
                </RouterLink>
              ))}
            </nav>
          </div>
        </div>
        <Content>{active?.children}</Content>
      </>
    );
  },
  { Route: TabRoute },
);

/* ---------- Panels ---------- */

/** A bordered panel with a title, optional subtitle, actions and a footer link. */
export const InfoCard = ({ title, subheader, action, deepLink, noPadding, children }: {
  title?: ReactNode; subheader?: ReactNode; action?: ReactNode; deepLink?: { title: string; link: string };
  noPadding?: boolean; children?: ReactNode;
}) => (
  <div className="ssp-panel">
    {(title || action) && (
      <div className="ssp-panel-head">
        <div className="ssp-panel-title">
          {title && <h3>{title}</h3>}
          {subheader && <p>{subheader}</p>}
        </div>
        {action}
      </div>
    )}
    <div className={cx('ssp-panel-body', noPadding && 'is-flush')}>{children}</div>
    {deepLink && (
      <div className="ssp-panel-foot">
        <RouterLink to={deepLink.link}>{deepLink.title} →</RouterLink>
      </div>
    )}
  </div>
);

/** Labels and values, two columns. */
export const StructuredMetadataTable = ({ metadata }: { metadata: Record<string, ReactNode> }) => (
  <dl className="ssp-kv">
    {Object.entries(metadata).map(([k, v]) => [
      <dt key={`${k}-k`}>{k}</dt>,
      <dd key={`${k}-v`}>{v === '' || v === undefined || v === null || (Array.isArray(v) && v.length === 0) ? <span className="ssp-muted">—</span> : v}</dd>,
    ])}
  </dl>
);

/** A number on a dashboard, linking to where it comes from. */
export const StatCard = ({ value, label, to, tone }: { value: ReactNode; label: string; to?: string; tone?: 'ok' | 'warn' | 'error' }) => {
  const body = (
    <>
      <div className="ssp-stat-label">
        <span className={cx('ssp-stat-dot', tone && `is-${tone}`)} />
        {label}
      </div>
      <div className={cx('ssp-stat-value', (tone === 'warn' || tone === 'error') && `is-${tone}`)}>{value}</div>
    </>
  );
  return to ? <RouterLink className="ssp-stat" to={to}>{body}</RouterLink> : <div className="ssp-stat">{body}</div>;
};

/** A row of stat cards. */
export const Stats = ({ children }: { children?: ReactNode }) => (
  <div className="ssp-grid">
    {Children.toArray(children).map((c, i) => (
      <div className="ssp-col-3" key={i}>{c}</div>
    ))}
  </div>
);

/** A card that leads somewhere (templates, platform kinds). */
export const Tile = ({ to, icon, title, count, text, meta, action }: {
  to?: string; icon?: ReactNode; title: ReactNode; count?: ReactNode; text?: ReactNode; meta?: ReactNode; action?: ReactNode;
}) => {
  const body = (
    <>
      <div className="ssp-tile-head">
        {icon && <span className="ssp-tile-icon">{icon}</span>}
        <span className="ssp-tile-title">{title}</span>
        {count !== undefined && <span className="ssp-tile-count">{count}</span>}
      </div>
      {text && <div className="ssp-tile-text">{text}</div>}
      {meta && <div className="ssp-tile-meta">{meta}</div>}
      {action && <div className="ssp-tile-action">{action}</div>}
    </>
  );
  return to ? <Link to={to} className="ssp-tile">{body}</Link> : <div className="ssp-tile">{body}</div>;
};

export const Tiles = ({ children }: { children?: ReactNode }) => <div className="ssp-tiles">{children}</div>;

/* ---------- Feedback ---------- */

/** A message box: info, warning, error or success. */
export const Callout = ({ tone = 'info', title, children, onClose }: {
  tone?: 'info' | 'warn' | 'error' | 'ok'; title?: ReactNode; children?: ReactNode; onClose?: () => void;
}) => (
  <div className={cx('ssp-callout', `is-${tone}`)} role={tone === 'error' ? 'alert' : 'status'}>
    {Icons[tone === 'ok' ? 'ok' : tone]}
    <div className="ssp-callout-body">
      {title && <div className="ssp-callout-title">{title}</div>}
      {children}
    </div>
    {onClose && (
      <button type="button" className="ssp-callout-close" onClick={onClose} aria-label="Dismiss">
        ×
      </button>
    )}
  </div>
);

export const Progress = () => <div className="ssp-progress" role="progressbar" aria-label="Loading" />;

export const ResponseErrorPanel = ({ error }: { error: Error }) => (
  <Callout tone="error" title="Could not load this">
    {error.message}
  </Callout>
);

export const WarningPanel = ({ title, children }: { title?: ReactNode; children?: ReactNode }) => (
  <Callout tone="warn" title={children ? title : undefined}>
    {children ?? title}
  </Callout>
);

export const EmptyState = ({ title, children }: { title?: ReactNode; children?: ReactNode }) => (
  <div className="ssp-empty">
    {title && <h3>{title}</h3>}
    {children}
  </div>
);

/* ---------- Code and logs ---------- */

export const CodeSnippet = ({ text, showCopyCodeButton }: { text: string; language?: string; showCopyCodeButton?: boolean }) => {
  const [copied, setCopied] = useState(false);
  return (
    <pre className="ssp-code">
      {showCopyCodeButton && (
        <span className="ssp-code-copy">
          <Button
            small
            icon={Icons.copy}
            onClick={() => {
              navigator.clipboard?.writeText(text);
              setCopied(true);
              setTimeout(() => setCopied(false), 1500);
            }}
          >
            {copied ? 'Copied' : 'Copy'}
          </Button>
        </span>
      )}
      {text}
    </pre>
  );
};

/** Log lines; lines starting with "==>" are section heads. */
export const LogViewer = ({ text }: { text: string }) => (
  <pre className="ssp-log">
    {text.split('\n').map((l, i) => (
      <div key={i} className={cx('ssp-log-line', l.startsWith('==>') && 'ssp-log-head')}>
        {l || ' '}
      </div>
    ))}
  </pre>
);

/* ---------- Segmented tabs ---------- */

/** A row of pill tabs (kinds, groups), each with an optional count. */
export function Segmented<V extends string>({ value, options, onChange, label }: {
  value: V; options: { value: V; label: ReactNode; count?: number }[]; onChange: (v: V) => void; label?: string;
}) {
  return (
    <div className="ssp-seg" role="tablist" aria-label={label}>
      {options.map(o => (
        <button
          key={o.value}
          type="button"
          role="tab"
          aria-selected={o.value === value}
          className={cx('ssp-seg-item', o.value === value && 'is-active')}
          onClick={() => onChange(o.value)}
        >
          {o.label}
          {o.count !== undefined && <span className="ssp-seg-count">{o.count}</span>}
        </button>
      ))}
    </div>
  );
}

/* ---------- Table ---------- */

export type TableColumn<T> = {
  title: ReactNode;
  field?: string;
  render?: (row: T) => ReactNode;
  width?: string;
  /** Sort key; defaults to the field's value when there is a field. */
  sortValue?: (row: T) => string | number | undefined;
  /** Makes the column filterable from its header: the value(s) of a row in this column. */
  filter?: (row: T) => string | string[] | undefined;
};

const get = (o: any, path?: string) => (path ? path.split('.').reduce((v, k) => (v == null ? v : v[k]), o) : undefined);

const PAGE = 25;

const values = <T,>(c: TableColumn<T>, row: T): string[] => {
  const v = c.filter?.(row);
  if (v === undefined || v === '') return ['—'];
  return Array.isArray(v) ? (v.length ? v : ['—']) : [v];
};

/** The filter menu of a column header: its distinct values with counts, as checkboxes. */
function HeaderFilter<T>({ column, data, selected, onChange }: {
  column: TableColumn<T>; data: T[]; selected: Set<string>; onChange: (s: Set<string>) => void;
}) {
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState('');
  const [pos, setPos] = useState<{ top: number; left: number }>({ top: 0, left: 0 });
  const ref = useRef<HTMLDivElement>(null);
  const btn = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (!open) return undefined;
    const close = (e: MouseEvent) => !ref.current?.contains(e.target as Node) && setOpen(false);
    const esc = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    const scroll = (e: Event) => !ref.current?.contains(e.target as Node) && setOpen(false);
    document.addEventListener('mousedown', close);
    document.addEventListener('keydown', esc);
    window.addEventListener('scroll', scroll, true);
    return () => {
      document.removeEventListener('mousedown', close);
      document.removeEventListener('keydown', esc);
      window.removeEventListener('scroll', scroll, true);
    };
  }, [open]);
  const counts = new Map<string, number>();
  for (const row of data) for (const v of values(column, row)) counts.set(v, (counts.get(v) ?? 0) + 1);
  const all = [...counts.keys()].sort((a, b) => (a === '—' ? 1 : b === '—' ? -1 : a.localeCompare(b)));
  const shown = all.filter(v => v.toLowerCase().includes(q.toLowerCase()));
  const toggle = (v: string) => {
    const n = new Set(selected);
    if (n.has(v)) n.delete(v);
    else n.add(v);
    onChange(n);
  };
  return (
    <div className="ssp-hf" ref={ref} onClick={e => e.stopPropagation()}>
      <button
        type="button"
        className={cx('ssp-hf-btn', selected.size > 0 && 'is-active')}
        aria-label={`Filter ${typeof column.title === 'string' ? column.title : ''}`}
        aria-expanded={open}
        ref={btn}
        onClick={() => {
          const r = btn.current?.getBoundingClientRect();
          if (r) setPos({ top: r.bottom + 6, left: Math.min(r.left - 8, window.innerWidth - 256) });
          setOpen(o => !o);
        }}
      >
        {Icons.filter}
        {selected.size > 0 && <span className="ssp-hf-n">{selected.size}</span>}
      </button>
      {open && (
        <div className="ssp-pop" role="dialog" style={{ position: 'fixed', top: pos.top, left: pos.left }}>
          {all.length > 8 && (
            <input className="ssp-input ssp-pop-search" placeholder="Search values" value={q} onChange={e => setQ(e.target.value)} autoFocus />
          )}
          <div className="ssp-pop-list">
            {shown.map(v => (
              <label key={v} className="ssp-pop-item">
                <input type="checkbox" checked={selected.has(v)} onChange={() => toggle(v)} />
                <span className="ssp-pop-label">{v === '—' ? <span className="ssp-muted">(none)</span> : v}</span>
                <span className="ssp-pop-count">{counts.get(v)}</span>
              </label>
            ))}
            {shown.length === 0 && <div className="ssp-pop-empty">No values</div>}
          </div>
          <div className="ssp-pop-foot">
            <button type="button" className="ssp-link-btn" disabled={selected.size === 0} onClick={() => onChange(new Set())}>
              Clear
            </button>
            <button type="button" className="ssp-link-btn" onClick={() => setOpen(false)}>
              Done
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

/**
 * A data table: optional title bar with a count and search, sortable columns, filters in the
 * column headers, paging, loading skeleton and an empty state.
 */
export function Table<T extends object>({ title, columns, data, isLoading, options = {}, emptyContent, onRowClick, actions, toolbar }: {
  title?: ReactNode;
  columns: TableColumn<T>[];
  data: T[];
  isLoading?: boolean;
  options?: { paging?: boolean; pageSize?: number; search?: boolean; toolbar?: boolean };
  emptyContent?: ReactNode;
  onRowClick?: (event: unknown, row?: T) => void;
  actions?: ReactNode;
  /** Content at the start of the title bar instead of a title (for example kind tabs). */
  toolbar?: ReactNode;
}) {
  const [query, setQuery] = useState('');
  const [sort, setSort] = useState<{ col: number; dir: 1 | -1 }>();
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState<Record<number, Set<string>>>({});
  const pageSize = options.pageSize ?? PAGE;

  // Filters belong to a set of columns; a new set of columns (another kind) starts unfiltered.
  const columnKey = columns.map(c => (typeof c.title === 'string' ? c.title : '')).join('|');
  useEffect(() => setFilters({}), [columnKey]);

  const rows = useMemo(() => {
    let r = data;
    const q = query.trim().toLowerCase();
    if (q) r = r.filter(row => JSON.stringify(row).toLowerCase().includes(q));
    for (const [i, sel] of Object.entries(filters)) {
      const c = columns[Number(i)];
      if (c && sel.size) r = r.filter(row => values(c, row).some(v => sel.has(v)));
    }
    if (sort) {
      const c = columns[sort.col];
      const key = c.sortValue ?? ((row: T) => get(row, c.field));
      r = [...r].sort((a, b) => {
        const x = key(a) ?? '';
        const y = key(b) ?? '';
        return (typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y), undefined, { numeric: true })) * sort.dir;
      });
    }
    return r;
  }, [data, query, sort, columns, filters]);

  const active = Object.entries(filters).filter(([, v]) => v.size > 0);
  const paged = options.paging && rows.length > pageSize;
  const pages = Math.max(1, Math.ceil(rows.length / pageSize));
  const current = Math.min(page, pages - 1);
  const visible = paged ? rows.slice(current * pageSize, (current + 1) * pageSize) : rows;
  const showBar = options.toolbar !== false && (title || toolbar || options.search || actions);

  return (
    <div className="ssp-table-wrap">
      {showBar && (
        <div className="ssp-table-bar">
          <div className="ssp-table-title">
            {toolbar ?? (
              <>
                {title}
                {typeof title === 'string' && !isLoading && !/^\d/.test(title) && <span className="ssp-table-count">{data.length}</span>}
              </>
            )}
          </div>
          {options.search && (
            <label className="ssp-search">
              {Icons.search}
              <input
                className="ssp-input"
                placeholder="Search"
                aria-label="Search rows"
                value={query}
                onChange={e => {
                  setQuery(e.target.value);
                  setPage(0);
                }}
              />
            </label>
          )}
          {actions}
        </div>
      )}
      {active.length > 0 && (
        <div className="ssp-chips">
          <span className="ssp-muted ssp-small">
            {rows.length} of {data.length}
          </span>
          {active.map(([i, sel]) => (
            <span key={i} className="ssp-chip">
              <span className="ssp-muted">{columns[Number(i)]?.title}:</span> {[...sel].map(v => (v === '—' ? '(none)' : v)).join(', ')}
              <button
                type="button"
                aria-label="Remove filter"
                onClick={() => setFilters(f => ({ ...f, [i]: new Set() }))}
              >
                ×
              </button>
            </span>
          ))}
          <button type="button" className="ssp-link-btn" onClick={() => setFilters({})}>
            Clear all
          </button>
        </div>
      )}
      <div className="ssp-table-scroll">
        <table className="ssp-table">
          <thead>
            <tr>
              {columns.map((c, i) => {
                const sortable = !!(c.sortValue || c.field);
                const dir = sort?.col === i ? sort.dir : undefined;
                return (
                  <th
                    key={i}
                    style={c.width ? { width: c.width } : undefined}
                    className={sortable ? 'is-sortable' : undefined}
                    aria-sort={dir ? (dir === 1 ? 'ascending' : 'descending') : undefined}
                    onClick={sortable ? () => setSort(s => (s?.col === i ? (s.dir === 1 ? { col: i, dir: -1 } : undefined) : { col: i, dir: 1 })) : undefined}
                  >
                    <span className="ssp-th">
                      {c.title}
                      {dir && <span className="ssp-sort">{dir === 1 ? '▲' : '▼'}</span>}
                      {c.filter && (
                        <HeaderFilter
                          column={c}
                          data={data}
                          selected={filters[i] ?? new Set()}
                          onChange={sel => {
                            setFilters(f => ({ ...f, [i]: sel }));
                            setPage(0);
                          }}
                        />
                      )}
                    </span>
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody>
            {isLoading && data.length === 0
              ? [0, 1, 2].map(i => (
                  <tr key={i}>
                    {columns.map((_, j) => (
                      <td key={j}>
                        <div className="ssp-skel" style={{ width: `${50 + ((i * 7 + j * 13) % 40)}%` }} />
                      </td>
                    ))}
                  </tr>
                ))
              : visible.map((row, i) => (
                  <tr key={i} className={onRowClick ? 'is-clickable' : undefined} onClick={onRowClick ? e => onRowClick(e, row) : undefined}>
                    {columns.map((c, j) => (
                      <td key={j}>{c.render ? c.render(row) : String(get(row, c.field) ?? '')}</td>
                    ))}
                  </tr>
                ))}
          </tbody>
        </table>
        {!isLoading && rows.length === 0 && (
          <div className="ssp-table-empty">
            {query || active.length ? 'Nothing matches the search and filters.' : emptyContent ?? 'Nothing here yet.'}
          </div>
        )}
      </div>
      {paged && (
        <div className="ssp-table-foot">
          <span>
            {current * pageSize + 1}–{Math.min(rows.length, (current + 1) * pageSize)} of {rows.length}
          </span>
          <Button small disabled={current === 0} onClick={() => setPage(current - 1)}>
            Previous
          </Button>
          <Button small disabled={current >= pages - 1} onClick={() => setPage(current + 1)}>
            Next
          </Button>
        </div>
      )}
    </div>
  );
}
