// @ssp/module-ui (ADR-014): what a module's coded portal bundle uses. The portal gives React and
// its design system to bundles at load time (window.__sspShared), so a bundle never brings its
// own copy; this package gives them types and a few helpers.
import type { ComponentType } from 'react';

/** What a slot passes to its views: application, component, environment, binding, persona... */
export type SlotContext = Record<string, any>;

/** A call to the module's own API through the portal's proxy, as the signed-in user. */
export type ModuleCall = <T = any>(method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown) => Promise<T>;

export type ViewProps = { ctx: SlotContext; call: ModuleCall };

export type CodedView = { title?: string; path?: string; order?: number; component: ComponentType<ViewProps> };

/** Slots and their versions a bundle can fill. */
export type Slot =
  | 'component.tab@v1' | 'component.overview.card@v1' | 'environment.card.fact@v1' | 'environment.card.action@v1'
  | 'application.section@v1' | 'home.card@v1' | 'cluster.tab@v1' | 'platform.section@v1' | 'release.row.fact@v1'
  | 'header.action@v1' | 'page@v1';

/** A bundle's default export. */
export function defineModuleViews(views: Partial<Record<Slot, CodedView>>): { views: Partial<Record<Slot, CodedView>> } {
  return { views };
}

type Shared = { React: typeof import('react'); ui: Record<string, ComponentType<any> | any> };

/** The portal's React and design system (Table, Button, Callout, StatusBadge, InfoCard, ...). */
export function shared(): Shared {
  const s = (globalThis as any).__sspShared as Shared | undefined;
  if (!s) {
    throw new Error('@ssp/module-ui: not running inside the SSP portal');
  }
  return s;
}

/** Interpolates `{field}` like declarative views do. */
export function interpolate(template: string, scope: Record<string, any>): string {
  return template.replace(/\{([^{}]+)\}/g, (_m, p) => {
    const v = String(p).split('.').reduce((o: any, k: string) => (o == null ? o : o[k]), scope);
    return v == null ? '' : String(v);
  });
}
