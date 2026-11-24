import { useSyncExternalStore } from 'react';
import { useAsync } from 'react-use';
import { identityApiRef, useApi } from '@backstage/core-plugin-api';
/**
 * Who uses the portal (SSP-0001's roles). Each gets its own home page and navigation; what they
 * may change is still decided by the hub's RBAC and by who may merge in Git.
 */
export type Persona = 'developer' | 'platform-engineer' | 'operator' | 'sre';

export const PERSONAS: Record<Persona, { title: string; description: string; groups: string[] }> = {
  developer: {
    title: 'Developer',
    description: 'Builds and deploys the components of their team\'s applications.',
    groups: ['developers'],
  },
  'platform-engineer': {
    title: 'Platform engineer',
    description: 'Runs the fleet: clusters, types, traits, environments; reviews requests.',
    groups: ['platform-engineers'],
  },
  operator: {
    title: 'Operator',
    description: 'Approves releases into production and watches what runs there.',
    groups: ['operators'],
  },
  sre: {
    title: 'SRE',
    description: 'Keeps things running: incidents, health, logs and metrics.',
    groups: ['sre'],
  },
};

const KEY = 'ssp.persona';
const listeners = new Set<() => void>();

function read(): Persona | undefined {
  try {
    const v = window.localStorage.getItem(KEY);
    return v && v in PERSONAS ? (v as Persona) : undefined;
  } catch {
    return undefined;
  }
}

/** Chooses the persona the portal shows (kept in this browser). */
export function setPersona(p: Persona): void {
  try {
    window.localStorage.setItem(KEY, p);
  } catch {
    // Private windows: the choice lasts until the page reloads.
  }
  chosen = p;
  listeners.forEach(l => l());
}

let chosen: Persona | undefined = typeof window === 'undefined' ? undefined : read();

function subscribe(l: () => void) {
  listeners.add(l);
  return () => listeners.delete(l);
}

/** The persona from the signed-in user's groups (group:default/<name>), or undefined. */
export function personaFromGroups(refs: string[]): Persona | undefined {
  const groups = refs.map(r => r.replace(/^group:[^/]+\//, '').toLowerCase());
  return (Object.keys(PERSONAS) as Persona[]).find(p => PERSONAS[p].groups.some(g => groups.includes(g)));
}

/** The persona: chosen in this browser, else from the user's groups, else developer. */
export function usePersona(): Persona {
  const local = useSyncExternalStore(subscribe, () => chosen, () => undefined);
  const identity = useApi(identityApiRef);
  const fromGroups = useAsync(async () => personaFromGroups((await identity.getBackstageIdentity()).ownershipEntityRefs), [identity]);
  return local ?? fromGroups.value ?? 'developer';
}

type NavItem = { to: string; text: string; icon: NavIcon };

type NavIcon = 'home' | 'apps' | 'build' | 'incident' | 'plus' | 'request' | 'layers' | 'cluster' | 'shield' | 'pulse';

/** Each persona's navigation. */
export const NAV: Record<Persona, NavItem[]> = {
  developer: [
    { to: '/ssp', text: 'Home', icon: 'home' },
    { to: '/ssp/applications', text: 'Applications', icon: 'apps' },
    { to: '/ssp/builds', text: 'Builds', icon: 'build' },
    { to: '/ssp/incidents', text: 'Incidents', icon: 'incident' },
    { to: '/ssp/create', text: 'Create', icon: 'plus' },
    { to: '/ssp/requests', text: 'Requests', icon: 'request' },
  ],
  'platform-engineer': [
    { to: '/ssp', text: 'Home', icon: 'home' },
    { to: '/ssp/platform', text: 'Platform', icon: 'layers' },
    { to: '/ssp/clusters', text: 'Clusters', icon: 'cluster' },
    { to: '/ssp/applications', text: 'Applications', icon: 'apps' },
    { to: '/ssp/requests', text: 'Requests', icon: 'request' },
    { to: '/ssp/create', text: 'Create', icon: 'plus' },
  ],
  operator: [
    { to: '/ssp', text: 'Home', icon: 'home' },
    { to: '/ssp/production', text: 'Production', icon: 'shield' },
    { to: '/ssp/applications', text: 'Applications', icon: 'apps' },
    { to: '/ssp/incidents', text: 'Incidents', icon: 'incident' },
  ],
  sre: [
    { to: '/ssp', text: 'Home', icon: 'home' },
    { to: '/ssp/incidents', text: 'Incidents', icon: 'incident' },
    { to: '/ssp/health', text: 'Health', icon: 'pulse' },
    { to: '/ssp/clusters', text: 'Clusters', icon: 'cluster' },
    { to: '/ssp/production', text: 'Production', icon: 'shield' },
    { to: '/ssp/applications', text: 'Applications', icon: 'apps' },
  ],
};
