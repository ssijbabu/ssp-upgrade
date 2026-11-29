// Slots (ADR-014): named places in core pages that modules fill with views. A slot renders the
// declarative views and coded views of every enabled module for it, in order.
import { ReactNode } from 'react';
import { useApi } from '@backstage/core-plugin-api';
import { sspApiRef } from '../api';
import { GridItem, InfoCard } from '../ui';
import { CodedBoundary, useCodedViews } from './bundles';
import { PlacedView, useSlotViews } from './discovery';
import { holds } from './expr';
import { ModuleView, SlotContext } from './ViewRenderer';

/** Every view of a slot, each in a card (cards), a grid cell (grid) or as it is (plain). */
export const Slot = ({ name, ctx, wrap = 'plain' }: { name: string; ctx: SlotContext; wrap?: 'plain' | 'cards' | 'grid' }) => {
  const api = useApi(sspApiRef);
  const views = useSlotViews(name).filter(v => holds(v.spec.when, ctx));
  const coded = useCodedViews(name);
  const out: ReactNode[] = [];
  const place = (key: string, title: string | undefined, node: ReactNode) => {
    if (wrap === 'plain') out.push(<div key={key}>{node}</div>);
    else if (wrap === 'cards') out.push(<InfoCard key={key} title={title}>{node}</InfoCard>);
    else out.push(<GridItem key={key} span={6}><InfoCard title={title}>{node}</InfoCard></GridItem>);
  };
  for (const v of views) place(v.metadata.name, v.spec.title, <ModuleView view={v} ctx={ctx} />);
  for (const c of coded) {
    const C = c.component;
    place(
      `${c.module}.${c.path ?? c.title}`,
      c.title,
      <CodedBoundary module={c.module}>
        <C ctx={ctx} call={(method, path, body) => api.moduleCall(c.module, method as any, path, body)} />
      </CodedBoundary>,
    );
  }
  return <>{out}</>;
};

/** Tabs that modules add to a page (component.tab, cluster.tab): title, path and content. */
export function useSlotTabs(name: string, ctx: SlotContext): { key: string; title: string; path: string; node: ReactNode }[] {
  const api = useApi(sspApiRef);
  const views = useSlotViews(name).filter((v: PlacedView) => holds(v.spec.when, ctx));
  const coded = useCodedViews(name);
  return [
    ...views.map(v => ({
      key: v.metadata.name,
      title: v.spec.title ?? v.metadata.name,
      path: `/m/${v.module}/${v.spec.path ?? v.metadata.name}`,
      node: <ModuleView view={v} ctx={ctx} />,
    })),
    ...coded.map(c => {
      const C = c.component;
      return {
        key: `${c.module}.${c.path}`,
        title: c.title ?? c.module,
        path: `/m/${c.module}/${c.path ?? 'view'}`,
        node: (
          <CodedBoundary module={c.module}>
            <C ctx={ctx} call={(method, path, body) => api.moduleCall(c.module, method as any, path, body)} />
          </CodedBoundary>
        ),
      };
    }),
  ];
}
