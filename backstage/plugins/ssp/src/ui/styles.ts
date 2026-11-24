// The SSP portal's design system: one stylesheet with design tokens (CSS variables) for light and
// dark, and the classes the ui components use. Injected once (SspStyles); nothing here depends on
// Backstage's look.

export const css = String.raw`
:root {
  --ssp-font: Inter, "Segoe UI", system-ui, -apple-system, Roboto, "Helvetica Neue", Arial, sans-serif;
  --ssp-mono: "JetBrains Mono", "SFMono-Regular", Menlo, Consolas, "Liberation Mono", monospace;
  --ssp-radius: 8px;
  --ssp-radius-sm: 6px;
  --ssp-nav-width: 240px;

  --ssp-bg: #f6f7f9;
  --ssp-surface: #ffffff;
  --ssp-surface-2: #f9fafb;
  --ssp-hover: #f2f4f7;
  --ssp-border: #e4e7ec;
  --ssp-border-strong: #d0d5dd;
  --ssp-text: #101828;
  --ssp-text-2: #475467;
  --ssp-muted: #667085;
  --ssp-accent: #2f54eb;
  --ssp-accent-hover: #2442c9;
  --ssp-accent-soft: #eef2ff;
  --ssp-accent-text: #2442c9;
  --ssp-focus: 0 0 0 3px rgba(47, 84, 235, 0.25);
  --ssp-shadow: 0 1px 2px rgba(16, 24, 40, 0.05);
  --ssp-shadow-lg: 0 12px 24px -6px rgba(16, 24, 40, 0.12), 0 4px 8px -4px rgba(16, 24, 40, 0.06);

  --ssp-nav-bg: #0f1420;
  --ssp-nav-text: #c3c9d5;
  --ssp-nav-muted: #7d8699;
  --ssp-nav-hover: #1a2132;
  --ssp-nav-active: #222b40;
  --ssp-nav-border: #1f2738;

  --ssp-ok: #067647;      --ssp-ok-bg: #ecfdf3;      --ssp-ok-dot: #17b26a;
  --ssp-warn: #b54708;    --ssp-warn-bg: #fffaeb;    --ssp-warn-dot: #f79009;
  --ssp-error: #b42318;   --ssp-error-bg: #fef3f2;   --ssp-error-dot: #f04438;
  --ssp-info: #175cd3;    --ssp-info-bg: #eff8ff;    --ssp-info-dot: #2e90fa;
  --ssp-neutral: #344054; --ssp-neutral-bg: #f2f4f7; --ssp-neutral-dot: #98a2b3;
}
:root[data-ssp-theme="dark"] {
  --ssp-bg: #0b0e14;
  --ssp-surface: #121620;
  --ssp-surface-2: #161b26;
  --ssp-hover: #1a2030;
  --ssp-border: #232a38;
  --ssp-border-strong: #2f3848;
  --ssp-text: #e8eaef;
  --ssp-text-2: #b4bbc8;
  --ssp-muted: #8a93a6;
  --ssp-accent: #6b8cff;
  --ssp-accent-hover: #87a1ff;
  --ssp-accent-soft: #1b2340;
  --ssp-accent-text: #9db2ff;
  --ssp-focus: 0 0 0 3px rgba(107, 140, 255, 0.35);
  --ssp-shadow: 0 1px 2px rgba(0, 0, 0, 0.4);
  --ssp-shadow-lg: 0 12px 24px -6px rgba(0, 0, 0, 0.5);

  --ssp-nav-bg: #090c12;
  --ssp-nav-hover: #141a26;
  --ssp-nav-active: #1b2233;
  --ssp-nav-border: #171d29;

  --ssp-ok: #75e0a7;      --ssp-ok-bg: rgba(23, 178, 106, 0.12);
  --ssp-warn: #fec84b;    --ssp-warn-bg: rgba(247, 144, 9, 0.12);
  --ssp-error: #fda29b;   --ssp-error-bg: rgba(240, 68, 56, 0.12);
  --ssp-info: #84caff;    --ssp-info-bg: rgba(46, 144, 250, 0.12);
  --ssp-neutral: #cbd2dc; --ssp-neutral-bg: rgba(152, 162, 179, 0.14);
}

body { background: var(--ssp-bg); }

/* App shell */
.ssp-shell { display: flex; min-height: 100vh; background: var(--ssp-bg); color: var(--ssp-text); font-family: var(--ssp-font); }
.ssp-shell-nav { width: var(--ssp-nav-width); flex: none; position: sticky; top: 0; height: 100vh; }
.ssp-shell-main { flex: 1; min-width: 0; }

.ssp-nav { height: 100%; display: flex; flex-direction: column; background: var(--ssp-nav-bg); color: var(--ssp-nav-text);
  border-right: 1px solid var(--ssp-nav-border); font-family: var(--ssp-font); font-size: 13.5px; }
.ssp-nav-brand { display: flex; align-items: center; gap: 10px; padding: 18px 18px 16px; color: #fff; text-decoration: none; }
.ssp-nav-logo { width: 30px; height: 30px; border-radius: 8px; flex: none; display: grid; place-items: center;
  background: linear-gradient(135deg, #4f6bff 0%, #2f54eb 55%, #1d3bb8 100%); color: #fff; font-weight: 700; font-size: 13px; letter-spacing: .02em; }
.ssp-nav-name { font-weight: 600; font-size: 14px; line-height: 1.15; }
.ssp-nav-sub { font-size: 11.5px; color: var(--ssp-nav-muted); }
.ssp-nav-scroll { flex: 1; overflow-y: auto; padding: 4px 10px 12px; }
.ssp-nav-section { padding: 16px 10px 6px; font-size: 11px; font-weight: 600; letter-spacing: .06em; text-transform: uppercase; color: var(--ssp-nav-muted); }
.ssp-nav-item { display: flex; align-items: center; gap: 10px; height: 34px; padding: 0 10px; border-radius: 6px; color: var(--ssp-nav-text);
  text-decoration: none; font-weight: 500; transition: background .12s, color .12s; }
.ssp-nav-item svg { width: 18px; height: 18px; opacity: .8; flex: none; }
.ssp-nav-item:hover { background: var(--ssp-nav-hover); color: #fff; }
.ssp-nav-item.is-active { background: var(--ssp-nav-active); color: #fff; box-shadow: inset 2px 0 0 #6b8cff; }
.ssp-nav-item.is-active svg { opacity: 1; color: #9db2ff; }
.ssp-nav-item:focus-visible { outline: none; box-shadow: 0 0 0 2px #6b8cff; }
.ssp-nav-foot { border-top: 1px solid var(--ssp-nav-border); padding: 12px; display: flex; flex-direction: column; gap: 10px; }
.ssp-nav-field { display: flex; flex-direction: column; gap: 4px; }
.ssp-nav-label { font-size: 11px; color: var(--ssp-nav-muted); padding-left: 2px; }
.ssp-nav-select { appearance: none; width: 100%; height: 32px; padding: 0 28px 0 10px; border-radius: 6px; border: 1px solid var(--ssp-nav-border);
  background: var(--ssp-nav-hover) url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='10' height='6'%3E%3Cpath d='M1 1l4 4 4-4' stroke='%237d8699' stroke-width='1.5' fill='none'/%3E%3C/svg%3E") no-repeat right 10px center;
  color: #e8eaef; font: inherit; font-size: 13px; cursor: pointer; }
.ssp-nav-select:focus-visible { outline: none; box-shadow: 0 0 0 2px #6b8cff; }
.ssp-nav-user { display: flex; align-items: center; gap: 8px; }
.ssp-nav-avatar { width: 28px; height: 28px; border-radius: 50%; display: grid; place-items: center; background: #2a3347; color: #dfe4ee; font-size: 12px; font-weight: 600; flex: none; }
.ssp-nav-user-name { flex: 1; min-width: 0; font-size: 12.5px; color: #e8eaef; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ssp-nav-icon-btn { width: 28px; height: 28px; border-radius: 6px; display: grid; place-items: center; color: var(--ssp-nav-text); background: none; border: 0; cursor: pointer; text-decoration: none; }
.ssp-nav-icon-btn:hover { background: var(--ssp-nav-hover); color: #fff; }
.ssp-nav-icon-btn svg { width: 17px; height: 17px; }

/* Page */
.ssp-page { font-family: var(--ssp-font); color: var(--ssp-text); min-height: 100vh; background: var(--ssp-bg); }
.ssp-header { background: var(--ssp-surface); border-bottom: 1px solid var(--ssp-border); }
.ssp-header-inner { padding: 20px 32px 0; }
.ssp-header-top { display: flex; align-items: flex-start; gap: 24px; padding-bottom: 20px; }
.ssp-header-text { flex: 1; min-width: 0; }
.ssp-crumbs { display: flex; align-items: center; gap: 6px; font-size: 12.5px; color: var(--ssp-muted); margin-bottom: 6px; }
.ssp-crumbs a { color: var(--ssp-muted); text-decoration: none; }
.ssp-crumbs a:hover { color: var(--ssp-text); }
.ssp-crumbs-sep { opacity: .6; }
.ssp-title { margin: 0; font-size: 22px; line-height: 30px; font-weight: 600; letter-spacing: -0.01em; color: var(--ssp-text); display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.ssp-kind { font-size: 11px; font-weight: 600; letter-spacing: .04em; text-transform: uppercase; color: var(--ssp-accent-text); background: var(--ssp-accent-soft);
  padding: 2px 8px; border-radius: 999px; }
.ssp-subtitle { margin: 4px 0 0; font-size: 14px; line-height: 20px; color: var(--ssp-text-2); max-width: 900px; }
.ssp-subtitle a { color: inherit; }
.ssp-header-meta { display: flex; gap: 28px; flex-wrap: wrap; margin-top: 14px; }
.ssp-meta-label { font-size: 11.5px; color: var(--ssp-muted); margin-bottom: 2px; }
.ssp-meta-value { font-size: 13px; font-weight: 500; color: var(--ssp-text); }
.ssp-header-actions { display: flex; gap: 8px; align-items: center; flex: none; }
.ssp-live { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: var(--ssp-muted); margin-right: 4px; white-space: nowrap; }
.ssp-live-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--ssp-muted); opacity: 0.6; }
.ssp-live.is-on { color: var(--ssp-ok); }
.ssp-live.is-on .ssp-live-dot { background: var(--ssp-ok-dot, var(--ssp-ok)); opacity: 1; }
.ssp-live-dot.is-blink { animation: ssp-live-blink 0.9s ease-out; }
@keyframes ssp-live-blink { 0% { box-shadow: 0 0 0 0 var(--ssp-ok-dot, var(--ssp-ok)); } 100% { box-shadow: 0 0 0 7px transparent; } }
@media (prefers-reduced-motion: reduce) { .ssp-live-dot.is-blink { animation: none; } }
.ssp-tabs { display: flex; gap: 4px; overflow-x: auto; scrollbar-width: none; margin-bottom: -1px; }
.ssp-tab { position: relative; padding: 10px 12px 12px; font-size: 13.5px; font-weight: 500; color: var(--ssp-muted); text-decoration: none; white-space: nowrap; border-bottom: 2px solid transparent; }
.ssp-tab:hover { color: var(--ssp-text); }
.ssp-tab.is-active { color: var(--ssp-text); border-bottom-color: var(--ssp-accent); }
.ssp-tab:focus-visible { outline: none; box-shadow: var(--ssp-focus); border-radius: 6px 6px 0 0; }
.ssp-header:has(+ .ssp-tabbar) { border-bottom: 0; }
.ssp-header:has(+ .ssp-tabbar) .ssp-header-top { padding-bottom: 12px; }
.ssp-tabbar { background: var(--ssp-surface); border-bottom: 1px solid var(--ssp-border); position: sticky; top: 0; z-index: 5; }
.ssp-content { padding: 24px 32px 48px; }
.ssp-stack { display: flex; flex-direction: column; gap: 20px; }
.ssp-grid { display: grid; gap: 20px; grid-template-columns: repeat(12, minmax(0, 1fr)); }
.ssp-col-12 { grid-column: span 12; } .ssp-col-8 { grid-column: span 8; } .ssp-col-6 { grid-column: span 6; } .ssp-col-4 { grid-column: span 4; } .ssp-col-3 { grid-column: span 3; }
@media (max-width: 1100px) { .ssp-col-8, .ssp-col-6, .ssp-col-4 { grid-column: span 12; } .ssp-col-3 { grid-column: span 6; } }
@media (max-width: 720px) { .ssp-col-3 { grid-column: span 12; } .ssp-header-inner, .ssp-content { padding-left: 16px; padding-right: 16px; } .ssp-header-top { flex-direction: column; } }

.ssp-section-head { display: flex; align-items: flex-end; gap: 16px; margin: 8px 0 12px; }
.ssp-section-head h2 { margin: 0; font-size: 15px; font-weight: 600; color: var(--ssp-text); }
.ssp-section-head p { margin: 2px 0 0; font-size: 13px; color: var(--ssp-muted); }
.ssp-section-head > div:first-child { flex: 1; }

/* Panels */
.ssp-panel { background: var(--ssp-surface); border: 1px solid var(--ssp-border); border-radius: var(--ssp-radius); box-shadow: var(--ssp-shadow); min-width: 0; }
.ssp-panel-head { display: flex; align-items: center; gap: 12px; padding: 14px 18px; border-bottom: 1px solid var(--ssp-border); }
.ssp-panel-title { flex: 1; min-width: 0; }
.ssp-panel-title h3 { margin: 0; font-size: 14px; font-weight: 600; color: var(--ssp-text); }
.ssp-panel-title p { margin: 2px 0 0; font-size: 12.5px; color: var(--ssp-muted); }
.ssp-panel-body { padding: 16px 18px; }
.ssp-panel-body.is-flush { padding: 0; }
.ssp-panel-foot { padding: 10px 18px; border-top: 1px solid var(--ssp-border); font-size: 13px; }
.ssp-panel-foot a { color: var(--ssp-accent-text); text-decoration: none; font-weight: 500; }
.ssp-panel-foot a:hover { text-decoration: underline; }

/* Key/value */
.ssp-kv { display: grid; grid-template-columns: minmax(120px, 34%) 1fr; margin: 0; }
.ssp-kv dt { padding: 9px 0; font-size: 13px; color: var(--ssp-muted); border-bottom: 1px solid var(--ssp-border); }
.ssp-kv dd { margin: 0; padding: 9px 0; font-size: 13px; color: var(--ssp-text); border-bottom: 1px solid var(--ssp-border); min-width: 0; overflow-wrap: anywhere; }
.ssp-kv a, .ssp-panel-body a:not(.ssp-btn) { color: var(--ssp-accent-text); text-decoration: none; font-weight: 500; }
.ssp-kv a:hover, .ssp-panel-body a:not(.ssp-btn):hover { text-decoration: underline; }
.ssp-kv dt:nth-last-child(2), .ssp-kv dd:last-child { border-bottom: 0; }

/* Stat cards */
.ssp-stat { display: block; text-decoration: none; color: inherit; padding: 16px 18px; background: var(--ssp-surface); border: 1px solid var(--ssp-border);
  border-radius: var(--ssp-radius); box-shadow: var(--ssp-shadow); transition: border-color .12s, box-shadow .12s; height: 100%; box-sizing: border-box; }
a.ssp-stat:hover { border-color: var(--ssp-border-strong); box-shadow: var(--ssp-shadow-lg); }
a.ssp-stat:focus-visible { outline: none; box-shadow: var(--ssp-focus); }
.ssp-stat-label { font-size: 13px; color: var(--ssp-muted); display: flex; align-items: center; gap: 8px; }
.ssp-stat-value { font-size: 28px; line-height: 36px; font-weight: 600; letter-spacing: -0.02em; margin-top: 6px; color: var(--ssp-text); font-variant-numeric: tabular-nums; }
.ssp-stat-value.is-warn { color: var(--ssp-warn); } .ssp-stat-value.is-error { color: var(--ssp-error); }
.ssp-stat-dot { width: 8px; height: 8px; border-radius: 50%; background: var(--ssp-neutral-dot); }
.ssp-stat-dot.is-ok { background: var(--ssp-ok-dot); } .ssp-stat-dot.is-warn { background: var(--ssp-warn-dot); } .ssp-stat-dot.is-error { background: var(--ssp-error-dot); }

/* Tiles (template and platform cards) */
.ssp-tiles { display: grid; gap: 16px; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); }
.ssp-tile { display: flex; flex-direction: column; gap: 6px; padding: 16px 18px; background: var(--ssp-surface); border: 1px solid var(--ssp-border); border-radius: var(--ssp-radius);
  box-shadow: var(--ssp-shadow); color: inherit; text-decoration: none; transition: border-color .12s, box-shadow .12s; min-width: 0; }
a.ssp-tile:hover { border-color: var(--ssp-border-strong); box-shadow: var(--ssp-shadow-lg); }
a.ssp-tile:focus-visible { outline: none; box-shadow: var(--ssp-focus); }
.ssp-tile-head { display: flex; align-items: center; gap: 10px; }
.ssp-tile-icon { width: 32px; height: 32px; border-radius: 8px; display: grid; place-items: center; background: var(--ssp-accent-soft); color: var(--ssp-accent-text); flex: none; }
.ssp-tile-icon svg { width: 18px; height: 18px; }
.ssp-tile-title { font-size: 14px; font-weight: 600; color: var(--ssp-text); flex: 1; min-width: 0; }
.ssp-tile-count { font-size: 20px; font-weight: 600; font-variant-numeric: tabular-nums; }
.ssp-tile-text { font-size: 13px; line-height: 19px; color: var(--ssp-text-2); flex: 1; }
.ssp-tile-meta { font-size: 12px; color: var(--ssp-muted); display: flex; align-items: center; gap: 6px; margin-top: 4px; }
.ssp-tile-action { margin-top: 8px; font-size: 13px; font-weight: 500; color: var(--ssp-accent-text); }

/* Tables */
.ssp-table-wrap { background: var(--ssp-surface); border: 1px solid var(--ssp-border); border-radius: var(--ssp-radius); box-shadow: var(--ssp-shadow); min-width: 0; }
.ssp-panel .ssp-table-wrap { border: 0; box-shadow: none; border-radius: 0; }
.ssp-table-bar { display: flex; align-items: center; gap: 12px; padding: 12px 16px; border-bottom: 1px solid var(--ssp-border); }
.ssp-table-title { flex: 1; min-width: 0; font-size: 14px; font-weight: 600; color: var(--ssp-text); }
.ssp-table-count { font-weight: 500; color: var(--ssp-muted); margin-left: 6px; }
.ssp-search { position: relative; }
.ssp-search svg { position: absolute; left: 9px; top: 50%; transform: translateY(-50%); width: 16px; height: 16px; color: var(--ssp-muted); }
.ssp-input { height: 32px; padding: 0 10px 0 30px; width: 220px; border-radius: 6px; border: 1px solid var(--ssp-border-strong); background: var(--ssp-surface);
  color: var(--ssp-text); font: inherit; font-size: 13px; box-sizing: border-box; }
.ssp-input:focus { outline: none; border-color: var(--ssp-accent); box-shadow: var(--ssp-focus); }
.ssp-table-scroll { overflow-x: auto; }
.ssp-table { width: 100%; border-collapse: separate; border-spacing: 0; font-size: 13px; }
.ssp-table th { position: sticky; top: 0; text-align: left; font-weight: 500; font-size: 12px; color: var(--ssp-muted); background: var(--ssp-surface-2);
  padding: 9px 16px; border-bottom: 1px solid var(--ssp-border); white-space: nowrap; user-select: none; }
.ssp-table th.is-sortable { cursor: pointer; }
.ssp-table th.is-sortable:hover { color: var(--ssp-text); }
.ssp-sort { display: inline-block; margin-left: 4px; opacity: .7; font-size: 10px; }
.ssp-table td { padding: 11px 16px; border-bottom: 1px solid var(--ssp-border); color: var(--ssp-text); vertical-align: middle; }
.ssp-table tbody tr:last-child td { border-bottom: 0; }
.ssp-table tbody tr:hover td { background: var(--ssp-hover); }
.ssp-table tbody tr.is-clickable { cursor: pointer; }
.ssp-table a { color: var(--ssp-accent-text); text-decoration: none; font-weight: 500; }
.ssp-table a:hover { text-decoration: underline; }
.ssp-table code, .ssp-mono { font-family: var(--ssp-mono); font-size: 12px; color: var(--ssp-text-2); }
.ssp-table-empty { padding: 28px 16px; text-align: center; color: var(--ssp-muted); font-size: 13px; }
.ssp-table-foot { display: flex; align-items: center; justify-content: flex-end; gap: 8px; padding: 10px 16px; border-top: 1px solid var(--ssp-border); font-size: 12.5px; color: var(--ssp-muted); }
.ssp-skel { height: 12px; border-radius: 4px; background: linear-gradient(90deg, var(--ssp-hover), var(--ssp-border), var(--ssp-hover)); background-size: 200% 100%; animation: ssp-shimmer 1.2s infinite; }
@keyframes ssp-shimmer { 0% { background-position: 200% 0; } 100% { background-position: -200% 0; } }

/* Buttons */
.ssp-btn { display: inline-flex; align-items: center; justify-content: center; gap: 6px; height: 32px; padding: 0 12px; border-radius: 6px; font: inherit; font-size: 13px; font-weight: 500;
  border: 1px solid var(--ssp-border-strong); background: var(--ssp-surface); color: var(--ssp-text); cursor: pointer; text-decoration: none; white-space: nowrap; transition: background .12s, border-color .12s; }
.ssp-btn:hover { background: var(--ssp-hover); }
.ssp-btn:focus-visible { outline: none; box-shadow: var(--ssp-focus); }
.ssp-btn:disabled { opacity: .5; cursor: default; }
.ssp-btn svg { width: 16px; height: 16px; }
.ssp-btn.is-primary { background: var(--ssp-accent); border-color: var(--ssp-accent); color: #fff; }
.ssp-btn.is-primary:hover { background: var(--ssp-accent-hover); border-color: var(--ssp-accent-hover); }
.ssp-btn.is-sm { height: 28px; padding: 0 10px; font-size: 12.5px; }
.ssp-link { color: var(--ssp-accent-text); text-decoration: none; font-weight: 500; }
.ssp-link:hover { text-decoration: underline; }

/* Status */
.ssp-badge { display: inline-flex; align-items: center; gap: 6px; height: 22px; padding: 0 8px; border-radius: 999px; font-size: 12px; font-weight: 500; white-space: nowrap; line-height: 1; vertical-align: middle; }
.ssp-badge-dot { width: 6px; height: 6px; border-radius: 50%; flex: none; }
.ssp-badge.is-ok { color: var(--ssp-ok); background: var(--ssp-ok-bg); } .ssp-badge.is-ok .ssp-badge-dot { background: var(--ssp-ok-dot); }
.ssp-badge.is-warn { color: var(--ssp-warn); background: var(--ssp-warn-bg); } .ssp-badge.is-warn .ssp-badge-dot { background: var(--ssp-warn-dot); }
.ssp-badge.is-error { color: var(--ssp-error); background: var(--ssp-error-bg); } .ssp-badge.is-error .ssp-badge-dot { background: var(--ssp-error-dot); }
.ssp-badge.is-info { color: var(--ssp-info); background: var(--ssp-info-bg); } .ssp-badge.is-info .ssp-badge-dot { background: var(--ssp-info-dot); animation: ssp-pulse 1.6s ease-in-out infinite; }
.ssp-badge.is-neutral { color: var(--ssp-neutral); background: var(--ssp-neutral-bg); } .ssp-badge.is-neutral .ssp-badge-dot { background: var(--ssp-neutral-dot); }
@keyframes ssp-pulse { 50% { opacity: .35; } }
.ssp-tag { display: inline-flex; align-items: center; height: 20px; padding: 0 7px; border-radius: 4px; font-size: 11.5px; font-weight: 500; color: var(--ssp-text-2);
  background: var(--ssp-neutral-bg); margin-right: 4px; white-space: nowrap; }

/* Callouts */
.ssp-callout { display: flex; gap: 10px; align-items: flex-start; padding: 11px 14px; border-radius: var(--ssp-radius); border: 1px solid; font-size: 13px; line-height: 19px; }
.ssp-callout svg { width: 18px; height: 18px; flex: none; margin-top: 1px; }
.ssp-callout-body { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.ssp-callout-title { font-weight: 600; }
.ssp-callout a { color: inherit; font-weight: 600; }
.ssp-callout.is-info { color: var(--ssp-info); background: var(--ssp-info-bg); border-color: color-mix(in srgb, var(--ssp-info) 25%, transparent); }
.ssp-callout.is-warn { color: var(--ssp-warn); background: var(--ssp-warn-bg); border-color: color-mix(in srgb, var(--ssp-warn) 25%, transparent); }
.ssp-callout.is-error { color: var(--ssp-error); background: var(--ssp-error-bg); border-color: color-mix(in srgb, var(--ssp-error) 25%, transparent); }
.ssp-callout.is-ok { color: var(--ssp-ok); background: var(--ssp-ok-bg); border-color: color-mix(in srgb, var(--ssp-ok) 25%, transparent); }
.ssp-callout-close { background: none; border: 0; color: inherit; cursor: pointer; opacity: .7; padding: 0; font-size: 18px; line-height: 1; }

.ssp-progress { height: 2px; overflow: hidden; background: var(--ssp-accent-soft); position: relative; }
.ssp-progress::after { content: ""; position: absolute; inset: 0; width: 40%; background: var(--ssp-accent); animation: ssp-indet 1.1s ease-in-out infinite; }
@keyframes ssp-indet { 0% { transform: translateX(-100%); } 100% { transform: translateX(260%); } }

.ssp-code { position: relative; margin: 0; padding: 14px 16px; border-radius: var(--ssp-radius-sm); background: #0f1420; color: #d6dbe5; font-family: var(--ssp-mono);
  font-size: 12.5px; line-height: 19px; overflow: auto; white-space: pre; }
.ssp-code-copy { position: absolute; top: 8px; right: 8px; }
.ssp-log { height: 100%; box-sizing: border-box; margin: 0; padding: 12px 14px; border-radius: var(--ssp-radius-sm); background: #0b0f17; color: #cfd6e2;
  font-family: var(--ssp-mono); font-size: 12px; line-height: 18px; overflow: auto; white-space: pre-wrap; word-break: break-all; }
.ssp-log-line:hover { background: rgba(255, 255, 255, 0.04); }
.ssp-log-head { color: #8fb0ff; }

/* Alerts tab */
.ssp-alert-expr { display: block; max-width: 520px; font-family: var(--ssp-mono); font-size: 12px; line-height: 17px; white-space: pre-wrap; word-break: break-word;
  color: var(--ssp-text); background: var(--ssp-surface-2); border: 1px solid var(--ssp-border); border-radius: 6px; padding: 4px 7px; }
.ssp-err-text { color: var(--ssp-error); }

/* Logs tab */
.ssp-logs { display: flex; flex-direction: column; height: calc(100vh - 250px); min-height: 420px; border: 1px solid var(--ssp-border); border-radius: var(--ssp-radius);
  background: var(--ssp-surface); overflow: hidden; }
.ssp-logs-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 12px; padding: 12px 14px; border-bottom: 1px solid var(--ssp-border); }
select.ssp-control.ssp-logs-limit { width: auto; height: 32px; font-size: 13px; }
.ssp-switch.ssp-switch-sm { gap: 8px; font-size: 13px; color: var(--ssp-text-2); }
.ssp-logs-view { flex: 1; overflow: auto; background: #0b0f17; color: #cfd6e2; font-family: var(--ssp-mono); font-size: 12px; line-height: 19px; padding: 6px 0; }
.ssp-logs-row { display: flex; gap: 14px; padding: 0 14px; white-space: pre; border-left: 2px solid transparent; }
.ssp-logs-row:hover { background: rgba(255, 255, 255, 0.05); }
.ssp-logs-view.is-wrap .ssp-logs-msg { white-space: pre-wrap; word-break: break-word; }
.ssp-logs-time { flex: none; color: #7d8799; }
.ssp-logs-env { flex: none; width: 3ch; color: #8fb0ff; }
.ssp-logs-pod { flex: none; width: 17ch; overflow: hidden; text-overflow: ellipsis; color: #9aa5b8; }
.ssp-logs-msg { flex: 1; min-width: 0; }
.ssp-logs-row.is-error { border-left-color: #f06a6a; background: rgba(240, 106, 106, 0.08); }
.ssp-logs-row.is-error .ssp-logs-msg { color: #ffb4b4; }
.ssp-logs-row.is-warn { border-left-color: #e8b44c; }
.ssp-logs-row.is-warn .ssp-logs-msg { color: #f3d58f; }
.ssp-logs-row.is-debug .ssp-logs-msg { color: #8a93a3; }
.ssp-logs-empty { padding: 24px 14px; color: #8a93a3; font-family: var(--ssp-font); font-size: 13px; }
.ssp-logs-foot { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 6px 16px; padding: 8px 14px; border-top: 1px solid var(--ssp-border);
  font-size: 12px; color: var(--ssp-muted); }

/* Environment cards (Deploy tab). React Flow turns pointer events off on nodes that are neither
   draggable nor selectable; the cards' buttons and links must still be clickable. */
.react-flow__node .ssp-env { pointer-events: all; cursor: default; }
.ssp-env { width: 100%; min-width: 250px; }
.ssp-env .ssp-panel-body { padding: 12px 16px; }
.ssp-env .ssp-panel-head { padding: 12px 16px; }
.ssp-env-fact { display: flex; justify-content: space-between; gap: 12px; font-size: 13px; padding: 3px 0; }
.ssp-env-fact > span:last-child { text-align: right; min-width: 0; overflow-wrap: anywhere; }
.ssp-env-clusters { margin-top: 10px; padding-top: 10px; border-top: 1px dashed var(--ssp-border); display: flex; flex-direction: column; gap: 6px; }
.ssp-env-cluster { display: flex; justify-content: space-between; align-items: center; gap: 8px; font-size: 13px; }

.ssp-empty { padding: 40px 24px; text-align: center; color: var(--ssp-muted); font-size: 13px; }
.ssp-empty h3 { margin: 0 0 4px; font-size: 14px; color: var(--ssp-text); font-weight: 600; }
.ssp-muted { color: var(--ssp-muted); }
.ssp-text-2 { color: var(--ssp-text-2); }
.ssp-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.ssp-small { font-size: 12.5px; }

/* Segmented tabs */
.ssp-seg { display: inline-flex; flex-wrap: wrap; gap: 2px; padding: 3px; border-radius: 8px; background: var(--ssp-neutral-bg); }
.ssp-seg-item { display: inline-flex; align-items: center; gap: 6px; height: 28px; padding: 0 11px; border: 0; border-radius: 6px; background: none; color: var(--ssp-text-2);
  font: inherit; font-size: 13px; font-weight: 500; cursor: pointer; white-space: nowrap; }
.ssp-seg-item:hover { color: var(--ssp-text); }
.ssp-seg-item.is-active { background: var(--ssp-surface); color: var(--ssp-text); box-shadow: 0 1px 2px rgba(16,24,40,.08), 0 0 0 1px var(--ssp-border); }
.ssp-seg-item:focus-visible { outline: none; box-shadow: var(--ssp-focus); }
.ssp-seg-count { font-size: 11.5px; color: var(--ssp-muted); font-variant-numeric: tabular-nums; }

/* Header filters */
.ssp-th { display: inline-flex; align-items: center; gap: 4px; }
.ssp-hf { position: relative; display: inline-flex; }
.ssp-hf-btn { display: inline-flex; align-items: center; gap: 2px; height: 20px; min-width: 20px; padding: 0 3px; border-radius: 4px; border: 0; background: none; color: var(--ssp-muted); cursor: pointer; opacity: .55; }
.ssp-table th:hover .ssp-hf-btn, .ssp-hf-btn[aria-expanded="true"] { opacity: 1; }
.ssp-hf-btn:hover { background: var(--ssp-hover); color: var(--ssp-text); }
.ssp-hf-btn.is-active { opacity: 1; color: var(--ssp-accent-text); background: var(--ssp-accent-soft); }
.ssp-hf-btn svg { width: 13px; height: 13px; }
.ssp-hf-n { font-size: 10.5px; font-weight: 600; }
.ssp-pop { position: absolute; top: calc(100% + 6px); left: -8px; z-index: 30; width: 240px; background: var(--ssp-surface); border: 1px solid var(--ssp-border);
  border-radius: var(--ssp-radius); box-shadow: var(--ssp-shadow-lg); text-transform: none; letter-spacing: 0; font-weight: 400; color: var(--ssp-text); cursor: default; }
.ssp-pop-search { width: calc(100% - 16px) !important; margin: 8px; padding-left: 10px !important; }
.ssp-pop-list { max-height: 260px; overflow-y: auto; padding: 4px; }
.ssp-pop-item { display: flex; align-items: center; gap: 8px; padding: 6px 8px; border-radius: 6px; font-size: 13px; cursor: pointer; }
.ssp-pop-item:hover { background: var(--ssp-hover); }
.ssp-pop-item input { accent-color: var(--ssp-accent); margin: 0; }
.ssp-pop-label { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ssp-pop-count { font-size: 12px; color: var(--ssp-muted); font-variant-numeric: tabular-nums; }
.ssp-pop-empty { padding: 10px; font-size: 13px; color: var(--ssp-muted); }
.ssp-pop-foot { display: flex; justify-content: space-between; padding: 8px 12px; border-top: 1px solid var(--ssp-border); }
.ssp-link-btn { background: none; border: 0; padding: 0; font: inherit; font-size: 12.5px; font-weight: 500; color: var(--ssp-accent-text); cursor: pointer; }
.ssp-link-btn:disabled { color: var(--ssp-muted); cursor: default; }
.ssp-chips { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; padding: 10px 16px; border-bottom: 1px solid var(--ssp-border); background: var(--ssp-surface-2); }
.ssp-chip { display: inline-flex; align-items: center; gap: 4px; height: 24px; padding: 0 4px 0 9px; border-radius: 999px; background: var(--ssp-surface); border: 1px solid var(--ssp-border); font-size: 12.5px; }
.ssp-chip button { width: 18px; height: 18px; border-radius: 50%; border: 0; background: none; color: var(--ssp-muted); cursor: pointer; font-size: 14px; line-height: 1; }
.ssp-chip button:hover { background: var(--ssp-hover); color: var(--ssp-text); }
.ssp-cell-title { font-weight: 500; }
.ssp-cell-sub { font-size: 12px; color: var(--ssp-muted); margin-top: 2px; max-width: 440px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ssp-entity-icon { width: 28px; height: 28px; border-radius: 7px; display: inline-grid; place-items: center; background: var(--ssp-neutral-bg); color: var(--ssp-text-2); flex: none; }
.ssp-entity-icon svg { width: 16px; height: 16px; }

/* Forms */
.ssp-form { display: flex; flex-direction: column; gap: 20px; }
.ssp-field { display: flex; flex-direction: column; gap: 6px; }
.ssp-label { font-size: 13px; font-weight: 600; color: var(--ssp-text); }
.ssp-req { color: var(--ssp-error-dot); margin-left: 2px; }
.ssp-help { font-size: 12.5px; color: var(--ssp-muted); line-height: 18px; }
.ssp-err { font-size: 12.5px; color: var(--ssp-error); }
.ssp-control { width: 100%; box-sizing: border-box; height: 36px; padding: 0 11px; border-radius: 6px; border: 1px solid var(--ssp-border-strong); background: var(--ssp-surface);
  color: var(--ssp-text); font: inherit; font-size: 14px; transition: border-color .12s, box-shadow .12s; }
.ssp-control:focus { outline: none; border-color: var(--ssp-accent); box-shadow: var(--ssp-focus); }
.ssp-control.is-invalid { border-color: var(--ssp-error-dot); }
select.ssp-control { appearance: none; padding-right: 32px; cursor: pointer;
  background: var(--ssp-surface) url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='10' height='6'%3E%3Cpath d='M1 1l4 4 4-4' stroke='%23667085' stroke-width='1.5' fill='none'/%3E%3C/svg%3E") no-repeat right 12px center; }
textarea.ssp-control { height: auto; padding: 9px 11px; line-height: 20px; resize: vertical; }
textarea.ssp-control.is-code { font-family: var(--ssp-mono); font-size: 12.5px; line-height: 19px; background: var(--ssp-surface-2); }
.ssp-control-sm { max-width: 200px; }
.ssp-choices { display: grid; gap: 10px; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); }
.ssp-choice { display: flex; gap: 10px; align-items: flex-start; padding: 11px 13px; border-radius: var(--ssp-radius); border: 1px solid var(--ssp-border-strong); background: var(--ssp-surface);
  cursor: pointer; font-size: 13.5px; line-height: 19px; transition: border-color .12s, background .12s; }
.ssp-choice:hover { border-color: var(--ssp-accent); }
.ssp-choice.is-on { border-color: var(--ssp-accent); background: var(--ssp-accent-soft); box-shadow: 0 0 0 1px var(--ssp-accent); }
.ssp-choice input { accent-color: var(--ssp-accent); margin: 2px 0 0; }
.ssp-switch { display: inline-flex; align-items: center; gap: 10px; cursor: pointer; font-size: 13.5px; }
.ssp-switch input { position: absolute; opacity: 0; width: 0; height: 0; }
.ssp-switch-track { width: 34px; height: 20px; border-radius: 999px; background: var(--ssp-border-strong); position: relative; transition: background .15s; flex: none; }
.ssp-switch-track::after { content: ""; position: absolute; top: 2px; left: 2px; width: 16px; height: 16px; border-radius: 50%; background: #fff; box-shadow: 0 1px 2px rgba(0,0,0,.2); transition: transform .15s; }
.ssp-switch input:checked + .ssp-switch-track { background: var(--ssp-accent); }
.ssp-switch input:checked + .ssp-switch-track::after { transform: translateX(14px); }
.ssp-switch input:focus-visible + .ssp-switch-track { box-shadow: var(--ssp-focus); }
.ssp-tags-input { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; min-height: 36px; padding: 4px 6px; box-sizing: border-box; border-radius: 6px; border: 1px solid var(--ssp-border-strong); background: var(--ssp-surface); cursor: text; }
.ssp-tags-input:focus-within { border-color: var(--ssp-accent); box-shadow: var(--ssp-focus); }
.ssp-tags-input input { flex: 1; min-width: 140px; border: 0; outline: none; background: none; color: var(--ssp-text); font: inherit; font-size: 14px; height: 26px; }
.ssp-tags-input .ssp-chip { height: 24px; }

/* Wizard */
.ssp-wizard { display: grid; grid-template-columns: 240px minmax(0, 1fr); gap: 28px; align-items: start; }
@media (max-width: 900px) { .ssp-wizard { grid-template-columns: 1fr; } }
.ssp-steps { list-style: none; margin: 0; padding: 0; position: sticky; top: 16px; }
.ssp-step { display: flex; gap: 12px; padding: 0 0 22px; position: relative; }
.ssp-step:not(:last-child)::before { content: ""; position: absolute; left: 13px; top: 30px; bottom: 4px; width: 2px; background: var(--ssp-border); }
.ssp-step.is-done:not(:last-child)::before { background: var(--ssp-accent); }
.ssp-step-dot { width: 28px; height: 28px; border-radius: 50%; display: grid; place-items: center; flex: none; font-size: 12.5px; font-weight: 600;
  border: 2px solid var(--ssp-border-strong); color: var(--ssp-muted); background: var(--ssp-surface); box-sizing: border-box; }
.ssp-step-dot svg { width: 14px; height: 14px; }
.ssp-step.is-current .ssp-step-dot { border-color: var(--ssp-accent); color: var(--ssp-accent-text); box-shadow: 0 0 0 4px var(--ssp-accent-soft); }
.ssp-step.is-done .ssp-step-dot { border-color: var(--ssp-accent); background: var(--ssp-accent); color: #fff; }
.ssp-step.is-failed .ssp-step-dot { border-color: var(--ssp-error-dot); background: var(--ssp-error-dot); color: #fff; }
.ssp-step.is-running .ssp-step-dot { border-color: var(--ssp-info-dot); color: var(--ssp-info); }
.ssp-step-text { padding-top: 4px; min-width: 0; }
.ssp-step-title { font-size: 13.5px; font-weight: 600; color: var(--ssp-text); }
.ssp-step:not(.is-current):not(.is-done) .ssp-step-title { color: var(--ssp-text-2); font-weight: 500; }
.ssp-step-sub { font-size: 12px; color: var(--ssp-muted); margin-top: 2px; }
button.ssp-step-btn { all: unset; cursor: pointer; display: contents; }
.ssp-wizard-foot { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 14px 18px; border-top: 1px solid var(--ssp-border); background: var(--ssp-surface-2); border-radius: 0 0 var(--ssp-radius) var(--ssp-radius); }
.ssp-review { display: grid; grid-template-columns: minmax(140px, 30%) 1fr; margin: 0; }
.ssp-review dt { padding: 10px 0; font-size: 13px; color: var(--ssp-muted); border-bottom: 1px solid var(--ssp-border); }
.ssp-review dd { margin: 0; padding: 10px 0; font-size: 13px; border-bottom: 1px solid var(--ssp-border); overflow-wrap: anywhere; }
.ssp-review-group { grid-column: 1 / -1; font-size: 12px; font-weight: 600; letter-spacing: .04em; text-transform: uppercase; color: var(--ssp-muted); padding: 16px 0 4px; }
.ssp-review pre { margin: 0; max-height: 160px; overflow: auto; font-family: var(--ssp-mono); font-size: 12px; background: var(--ssp-surface-2); padding: 8px 10px; border-radius: 6px; }

/* Relations diagram */
.ssp-rel-node { display: flex; align-items: center; gap: 10px; width: 210px; padding: 9px 12px; box-sizing: border-box; border-radius: var(--ssp-radius);
  background: var(--ssp-surface); border: 1px solid var(--ssp-border-strong); box-shadow: var(--ssp-shadow); cursor: pointer; font-family: var(--ssp-font); }
.ssp-rel-node:hover { border-color: var(--ssp-accent); }
.ssp-rel-node.is-center { border-color: var(--ssp-accent); box-shadow: 0 0 0 3px var(--ssp-accent-soft); cursor: default; }
.ssp-rel-kind { font-size: 10.5px; font-weight: 600; letter-spacing: .05em; text-transform: uppercase; color: var(--ssp-muted); }
.ssp-rel-name { font-size: 13px; font-weight: 600; color: var(--ssp-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ssp-panel .react-flow { background: var(--ssp-surface); border-radius: var(--ssp-radius); }
.ssp-panel .react-flow__controls { box-shadow: var(--ssp-shadow); border: 1px solid var(--ssp-border); border-radius: 6px; overflow: hidden; }
.ssp-panel .react-flow__controls-button { background: var(--ssp-surface); border-bottom: 1px solid var(--ssp-border); fill: var(--ssp-text-2); }
a.ssp-tag { text-decoration: none; color: var(--ssp-text-2); }
a.ssp-tag:hover { background: var(--ssp-accent-soft); color: var(--ssp-accent-text); }

/* Drop zone style input row */
.ssp-inline-form { display: flex; gap: 10px; align-items: flex-start; }
.ssp-inline-form .ssp-control { flex: 1; }

/* Backstage UI (catalog and other non-SSP pages) takes the portal's tokens. */
.ssp-shell {
  --bui-font-regular: var(--ssp-font); --bui-font-monospace: var(--ssp-mono);
  --bui-bg-app: var(--ssp-bg); --bui-bg-neutral-1: var(--ssp-surface); --bui-bg-neutral-1-hover: var(--ssp-hover);
  --bui-bg-solid: var(--ssp-accent); --bui-bg-solid-hover: var(--ssp-accent-hover); --bui-bg-solid-pressed: var(--ssp-accent-hover);
  --bui-fg-primary: var(--ssp-text); --bui-fg-secondary: var(--ssp-muted); --bui-fg-solid: #fff;
  --bui-border-1: var(--ssp-border); --bui-border-2: var(--ssp-border-strong);
}

/* Backstage pages that are not SSP's (catalog, templates): plain headers in the portal's style. */
.ssp-shell-main header[class*="BackstageHeader-header"] { background: var(--ssp-surface) !important; background-image: none !important; box-shadow: none !important;
  border-bottom: 1px solid var(--ssp-border); color: var(--ssp-text) !important; padding: 20px 32px !important; }
.ssp-shell-main header[class*="BackstageHeader-header"] * { color: var(--ssp-text); }
.ssp-shell-main [class*="BackstageHeader-title"] { font-size: 22px !important; font-weight: 600 !important; letter-spacing: -0.01em; }
.ssp-shell-main [class*="BackstageHeader-subtitle"], .ssp-shell-main [class*="BackstageHeader-type"] { color: var(--ssp-text-2) !important; opacity: 1 !important; }
`;
