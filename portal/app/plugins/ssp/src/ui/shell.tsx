// The portal's frame: a dark navigation rail on the left (persona navigation, other tools, "View
// as", theme and user) and the page on the right. Replaces Backstage's sidebar and layout.
import { ReactNode, useEffect, useSyncExternalStore } from 'react';
import { Link as RouterLink, useLocation } from 'react-router-dom';
import { useAsync } from 'react-use';
import { appThemeApiRef, identityApiRef, useApi } from '@backstage/core-plugin-api';
import { useTheme } from '@material-ui/core';
import { NAV, PERSONAS, Persona, setPersona, usePersona } from '../persona';
import { Icons, SspStyles } from './components';
import { ModulesProvider, useModuleNav } from '../modules';

/** Sets `data-ssp-theme` on <html> from the Material UI theme, so the design tokens follow it. */
const ThemeSync = () => {
  const type = (useTheme().palette as any).type ?? 'light';
  useEffect(() => {
    document.documentElement.dataset.sspTheme = type;
  }, [type]);
  return null;
};

/** The app layout: navigation and content. */
export const AppShell = ({ nav, children }: { nav: ReactNode; children: ReactNode }) => (
  // Modules are known to the whole frame: the navigation lists their pages (ADR-014).
  <ModulesProvider>
    <div className="ssp-shell">
      <SspStyles />
      <ThemeSync />
      <aside className="ssp-shell-nav">{nav}</aside>
      <main className="ssp-shell-main">{children}</main>
    </div>
  </ModulesProvider>
);

export type ExtraNavItem = { title: string; href: string; icon?: keyof typeof Icons };

const NavItem = ({ to, title, icon, exact }: { to: string; title: string; icon: ReactNode; exact?: boolean }) => {
  const { pathname } = useLocation();
  const active = exact ? pathname === to || pathname === `${to}/` : pathname === to || pathname.startsWith(`${to}/`);
  return (
    <RouterLink to={to} className={`ssp-nav-item${active ? ' is-active' : ''}`} aria-current={active ? 'page' : undefined}>
      {icon}
      <span>{title}</span>
    </RouterLink>
  );
};

const useActiveTheme = () => {
  const api = useApi(appThemeApiRef);
  const id = useSyncExternalStore(
    cb => {
      const sub = api.activeThemeId$().subscribe(() => cb());
      return () => sub.unsubscribe();
    },
    () => api.getActiveThemeId(),
  );
  const type = (useTheme().palette as any).type ?? 'light';
  return { id: id ?? type, dark: type === 'dark', set: (t: string) => api.setActiveThemeId(t) };
};

const initials = (name: string) =>
  name
    .split(/[\s._-]+/)
    .filter(Boolean)
    .slice(0, 2)
    .map(s => s[0]!.toUpperCase())
    .join('') || 'U';

/** The navigation rail. `extra` are other tools of the app (catalog, docs...). */
export const SspNav = ({ extra = [] }: { extra?: ExtraNavItem[] }) => {
  const persona = usePersona();
  const identity = useApi(identityApiRef);
  const profile = useAsync(() => identity.getProfileInfo(), [identity]);
  const theme = useActiveTheme();
  const name = profile.value?.displayName ?? 'Guest';
  const modulePages = useModuleNav(persona);
  return (
    <nav className="ssp-nav" aria-label="Main">
      <RouterLink to="/ssp" className="ssp-nav-brand">
        <span className="ssp-nav-logo">SSP</span>
        <span>
          <div className="ssp-nav-name">Self-Service Platform</div>
          <div className="ssp-nav-sub">{PERSONAS[persona].title} workspace</div>
        </span>
      </RouterLink>
      <div className="ssp-nav-scroll">
        {NAV[persona].map(i => (
          <NavItem key={i.to} to={i.to} title={i.text} icon={Icons[i.icon]} exact={i.to === '/ssp'} />
        ))}
        {modulePages.length > 0 && <div className="ssp-nav-section">Modules</div>}
        {modulePages.map(i => (
          <NavItem key={i.to} to={i.to} title={i.text} icon={(Icons as any)[i.icon ?? 'layers'] ?? Icons.layers} />
        ))}
        {extra.length > 0 && <div className="ssp-nav-section">Tools</div>}
        {extra.map(i => (
          <NavItem key={i.href} to={i.href} title={i.title} icon={Icons[i.icon ?? 'catalog']} />
        ))}
      </div>
      <div className="ssp-nav-foot">
        <label className="ssp-nav-field">
          <span className="ssp-nav-label">View as</span>
          <select className="ssp-nav-select" value={persona} onChange={e => setPersona(e.target.value as Persona)} aria-label="View as persona">
            {(Object.keys(PERSONAS) as Persona[]).map(p => (
              <option key={p} value={p}>
                {PERSONAS[p].title}
              </option>
            ))}
          </select>
        </label>
        <div className="ssp-nav-user">
          <span className="ssp-nav-avatar" aria-hidden="true">{initials(name)}</span>
          <span className="ssp-nav-user-name" title={profile.value?.email ?? name}>{name}</span>
          <button
            type="button"
            className="ssp-nav-icon-btn"
            onClick={() => theme.set(theme.dark ? 'light' : 'dark')}
            title={theme.dark ? 'Light theme' : 'Dark theme'}
            aria-label={theme.dark ? 'Switch to light theme' : 'Switch to dark theme'}
          >
            {theme.dark ? Icons.sun : Icons.moon}
          </button>
          <RouterLink to="/settings" className="ssp-nav-icon-btn" title="Settings" aria-label="Settings">
            {Icons.settings}
          </RouterLink>
        </div>
      </div>
    </nav>
  );
};
