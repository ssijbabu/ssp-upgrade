// Coded module views (ADR-014): for what declarative views cannot express. Loaded only for modules
// whose Module allows code (the backend serves the bundle only then), as an ES module that exports
// `views`: { 'component.tab@v1': { title, path, component } }. React and the design system are given
// to it, so bundles share them with the portal instead of bringing their own.
import * as React from 'react';
import { ComponentType, useEffect, useState } from 'react';
import { useApi } from '@backstage/core-plugin-api';
import { sspApiRef } from '../api';
import * as ui from '../ui';
import { Callout } from '../ui';
import { useModules } from './discovery';

export type CodedView = { title?: string; path?: string; order?: number; component: ComponentType<{ ctx: Record<string, any>; call: (method: string, path: string, body?: unknown) => Promise<any> }> };
type Bundle = { views: Record<string, CodedView> };

const loaded = new Map<string, Promise<Bundle>>();

function load(url: string): Promise<Bundle> {
  if (!loaded.has(url)) {
    (window as any).__sspShared = { React, ui };
    loaded.set(url, import(/* webpackIgnore: true */ url).then(m => (m.default ?? m) as Bundle));
  }
  return loaded.get(url)!;
}

/** Coded views of every module with an allowed bundle, for one slot. */
export function useCodedViews(slot: string): (CodedView & { module: string })[] {
  const api = useApi(sspApiRef);
  const { items } = useModules();
  const [views, setViews] = useState<(CodedView & { module: string })[]>([]);
  const withCode = items.filter(m => m.allowCode).map(m => m.name).join(',');
  useEffect(() => {
    let alive = true;
    (async () => {
      const out: (CodedView & { module: string })[] = [];
      for (const name of withCode ? withCode.split(',') : []) {
        try {
          const bundle = await load(await api.moduleBundleUrl(name));
          for (const [key, v] of Object.entries(bundle.views ?? {})) {
            if (key.split('@')[0] === slot) out.push({ ...v, module: name });
          }
        } catch {
          // A broken bundle shows nothing; the module's status says why (ADR-014: failure isolation).
        }
      }
      if (alive) setViews(out.sort((a, b) => (a.order ?? 100) - (b.order ?? 100)));
    })();
    return () => {
      alive = false;
    };
  }, [api, slot, withCode]);
  return views;
}

/** Renders a coded view; an error in it stays inside it. */
export class CodedBoundary extends React.Component<{ module: string; children?: React.ReactNode }, { error?: Error }> {
  state: { error?: Error } = {};

  static getDerivedStateFromError(error: Error) {
    return { error };
  }

  render() {
    if (this.state.error) {
      return <Callout tone="error" title={`The ${this.props.module} module's view failed`}>{this.state.error.message}</Callout>;
    }
    return this.props.children;
  }
}
