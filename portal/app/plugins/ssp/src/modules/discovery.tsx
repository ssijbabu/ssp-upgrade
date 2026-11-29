// Which modules are enabled (ADR-014): loaded once, and again whenever a module changes (a notice
// for kind "modules"), so enabling a module shows its views without reloading the page.
import { createContext, ReactNode, useContext, useEffect, useMemo } from 'react';
import { useApi } from '@backstage/core-plugin-api';
import { ModuleInfo, ModuleViewDef, sspApiRef } from '../api';
import { NOTICE_EVENT, Notice, useLive } from '../live';

type Modules = { items: ModuleInfo[]; loading: boolean; error?: Error; enabled: (name: string) => boolean };

const Ctx = createContext<Modules>({ items: [], loading: true, enabled: () => false });

export const ModulesProvider = ({ children }: { children: ReactNode }) => {
  const api = useApi(sspApiRef);
  const live = useLive(() => api.modules(), [api], 60000);
  const { retry } = live;
  useEffect(() => {
    const on = (e: Event) => {
      const notices = (e as CustomEvent<Notice[]>).detail ?? [];
      if (notices.some(n => n.kind === 'modules')) retry();
    };
    window.addEventListener(NOTICE_EVENT, on);
    return () => window.removeEventListener(NOTICE_EVENT, on);
  }, [retry]);
  const value = useMemo<Modules>(() => {
    const items = live.value ?? [];
    const names = new Set(items.map(m => m.name));
    return { items, loading: live.loading, error: live.error, enabled: (n: string) => names.has(n) };
  }, [live.value, live.loading, live.error]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
};

export const useModules = () => useContext(Ctx);

/** A view and the module it came from. */
export type PlacedView = ModuleViewDef & { module: string };

/** The views of every enabled module for a slot (`component.tab`), in order. */
export function useSlotViews(slot: string): PlacedView[] {
  const { items } = useModules();
  return useMemo(
    () =>
      items
        .flatMap(m => m.views.map(v => ({ ...v, module: m.name })))
        .filter(v => v.spec.slot.split('@')[0] === slot)
        .sort((a, b) => (a.spec.order ?? 100) - (b.spec.order ?? 100) || a.metadata.name.localeCompare(b.metadata.name)),
    [items, slot],
  );
}
