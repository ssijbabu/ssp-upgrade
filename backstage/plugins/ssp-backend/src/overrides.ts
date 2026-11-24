/**
 * A binding's overrides against the release's defaults (plan week 8): each overridden field with
 * the value the release would use and the value the binding sets.
 */
export type OverrideRow = { field: string; releaseDefault?: unknown; binding: unknown };

/** Defaults of an OpenAPI schema, as the template engine fills them (nested defaults need a parent). */
export function defaults(schema: any, root: any = schema, value?: any): any {
  if (!schema) return value;
  while (schema && schema.$ref && String(schema.$ref).startsWith('#/')) {
    schema = String(schema.$ref).substring(2).split('/').reduce((o: any, k: string) => o?.[k], root);
  }
  let v = value === undefined ? schema?.default : value;
  if (schema?.properties && (v === undefined || (typeof v === 'object' && v !== null && !Array.isArray(v)))) {
    if (v === undefined) return undefined;
    const out: any = { ...v };
    for (const [k, s] of Object.entries<any>(schema.properties)) {
      const d = defaults(s, root, out[k]);
      if (d !== undefined) out[k] = d;
    }
    v = out;
  }
  return v;
}

function flatten(prefix: string, v: any, out: Map<string, unknown>) {
  if (v !== null && typeof v === 'object' && !Array.isArray(v) && Object.keys(v).length > 0) {
    for (const [k, x] of Object.entries(v)) flatten(prefix ? `${prefix}.${k}` : k, x, out);
  } else {
    out.set(prefix, v);
  }
}

export function overrideDiff(release: any, binding: any): OverrideRow[] {
  const rows: OverrideRow[] = [];
  const o = binding?.spec?.overrides ?? {};
  const typeSchema = release?.spec?.componentType?.spec?.environmentConfigs?.openAPIV3Schema;
  const base = new Map<string, unknown>();
  flatten('', defaults(typeSchema, typeSchema, {}) ?? {}, base);
  const set = new Map<string, unknown>();
  flatten('', o.parameters ?? {}, set);
  for (const [k, v] of set) rows.push({ field: `parameters.${k}`, releaseDefault: base.get(k), binding: v });

  const traitSpecs = new Map<string, any>((release?.spec?.traits ?? []).map((t: any) => [t.name, t.spec]));
  const instances = new Map<string, any>();
  for (const t of release?.spec?.traitInstances ?? []) instances.set(t.instanceName ?? t.name, t);
  for (const [instance, values] of Object.entries<any>(o.traits ?? {})) {
    const inst = instances.get(instance);
    const schema = inst ? traitSpecs.get(inst.name)?.environmentConfigs?.openAPIV3Schema : undefined;
    const tb = new Map<string, unknown>();
    flatten('', defaults(schema, schema, inst?.environmentConfigs ?? {}) ?? {}, tb);
    const tv = new Map<string, unknown>();
    flatten('', values ?? {}, tv);
    for (const [k, v] of tv) rows.push({ field: `traits.${instance}.${k}`, releaseDefault: tb.get(k), binding: v });
  }

  const env = new Map<string, unknown>((release?.spec?.workload?.container?.env ?? []).map((e: any) => [e.name, e.value]));
  for (const e of o.env ?? []) rows.push({ field: `env.${e.name}`, releaseDefault: env.get(e.name), binding: e.value });
  const files = new Map<string, any>((release?.spec?.workload?.container?.files ?? []).map((f: any) => [f.name, f]));
  for (const f of o.files ?? []) rows.push({ field: `files.${f.name}`, releaseDefault: files.get(f.name)?.mountPath, binding: f.mountPath });
  return rows;
}
