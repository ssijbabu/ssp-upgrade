// A form from a template step's JSON schema, in the portal's style (no Backstage or RJSF look).
// Covers what SSP's templates use: strings (pattern, enum, textarea), integers, booleans, arrays of
// strings (tags or checkboxes), `dependencies` with `oneOf` branches chosen by a `const`, and an
// entity picker (`ui:field: EntityPicker`).
import { KeyboardEvent, ReactNode, useState } from 'react';
import { useAsync } from 'react-use';
import { useApi } from '@backstage/core-plugin-api';
import { catalogApiRef } from '@backstage/plugin-catalog-react';
import { stringifyEntityRef } from '@backstage/catalog-model';

export type Schema = Record<string, any>;
export type Values = Record<string, any>;

/** The step's fields: its properties plus those of the `dependencies.oneOf` branches that match. */
export function fieldsOf(schema: Schema, values: Values): { properties: Record<string, Schema>; required: string[] } {
  const properties: Record<string, Schema> = { ...(schema.properties ?? {}) };
  const required: string[] = [...(schema.required ?? [])];
  for (const [key, dep] of Object.entries<any>(schema.dependencies ?? {})) {
    for (const branch of dep?.oneOf ?? []) {
      const own = branch.properties?.[key];
      const matches = own?.const !== undefined ? values[key] === own.const : own?.enum ? own.enum.includes(values[key]) : true;
      if (!matches) continue;
      for (const [k, v] of Object.entries<any>(branch.properties ?? {})) if (k !== key) properties[k] = v;
      required.push(...(branch.required ?? []));
    }
  }
  return { properties, required };
}

/** Values with every missing default of the step filled in. */
export function withDefaults(schema: Schema, values: Values): Values {
  const out = { ...values };
  // Twice: a default can choose a branch whose fields have defaults too.
  for (let i = 0; i < 2; i++) {
    for (const [k, p] of Object.entries(fieldsOf(schema, out).properties)) {
      if (out[k] === undefined && p.default !== undefined) out[k] = p.default;
    }
  }
  return out;
}

const empty = (v: unknown) => v === undefined || v === null || v === '' || (Array.isArray(v) && v.length === 0);

/** The step's errors by field. */
export function validate(schema: Schema, values: Values): Record<string, string> {
  const { properties, required } = fieldsOf(schema, values);
  const errors: Record<string, string> = {};
  for (const [k, p] of Object.entries(properties)) {
    const v = values[k];
    if (empty(v)) {
      if (required.includes(k)) errors[k] = 'Required';
      continue;
    }
    if (p.type === 'string' && p.pattern && typeof v === 'string' && !new RegExp(p.pattern).test(v)) errors[k] = 'Does not have the expected format';
    if ((p.type === 'integer' || p.type === 'number') && typeof v === 'number') {
      if (p.type === 'integer' && !Number.isInteger(v)) errors[k] = 'Must be a whole number';
      else if (p.minimum !== undefined && v < p.minimum) errors[k] = `At least ${p.minimum}`;
      else if (p.maximum !== undefined && v > p.maximum) errors[k] = `At most ${p.maximum}`;
    }
    if (p.type === 'array' && Array.isArray(v)) {
      if (p.minItems && v.length < p.minItems) errors[k] = `At least ${p.minItems}`;
      const pattern = p.items?.pattern;
      const bad = pattern ? v.find((x: string) => !new RegExp(pattern).test(x)) : undefined;
      if (bad) errors[k] = `“${bad}” does not have the expected format`;
    }
  }
  return errors;
}

/** A value as the review step shows it. */
export function display(p: Schema, v: unknown): ReactNode {
  if (empty(v)) return <span className="ssp-muted">—</span>;
  if (p['ui:field'] === 'EntityPicker' && typeof v === 'string') return v.replace(/^[^:]+:(default\/)?/, '');
  const name = (x: unknown) => {
    const src = p.enum ? p : p.items;
    const i = src?.enum?.indexOf(x);
    return i !== undefined && i >= 0 && src.enumNames?.[i] ? src.enumNames[i] : String(x);
  };
  if (Array.isArray(v)) return v.map(name).join(', ');
  if (typeof v === 'boolean') return v ? 'Yes' : 'No';
  if (typeof v === 'string' && v.includes('\n')) return <pre>{v}</pre>;
  return name(v);
}

const Field = ({ id, p, required, error, children }: { id: string; p: Schema; required: boolean; error?: string; children: ReactNode }) => (
  <div className="ssp-field">
    {p.type !== 'boolean' && (
      <label className="ssp-label" htmlFor={id}>
        {p.title ?? id}
        {required && <span className="ssp-req" aria-hidden="true">*</span>}
      </label>
    )}
    {children}
    {error ? <div className="ssp-err" role="alert">{error}</div> : p.description && <div className="ssp-help">{p.description}</div>}
  </div>
);

const TagsInput = ({ id, value, onChange, invalid }: { id: string; value: string[]; onChange: (v: string[]) => void; invalid?: boolean }) => {
  const [text, setText] = useState('');
  const add = () => {
    const t = text.trim();
    if (t && !value.includes(t)) onChange([...value, t]);
    setText('');
  };
  const key = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter' || e.key === ',') {
      e.preventDefault();
      add();
    } else if (e.key === 'Backspace' && !text && value.length) onChange(value.slice(0, -1));
  };
  return (
    <div className={`ssp-tags-input${invalid ? ' is-invalid' : ''}`} onClick={() => document.getElementById(id)?.focus()}>
      {value.map(v => (
        <span key={v} className="ssp-chip">
          {v}
          <button type="button" aria-label={`Remove ${v}`} onClick={() => onChange(value.filter(x => x !== v))}>
            ×
          </button>
        </span>
      ))}
      <input id={id} value={text} onChange={e => setText(e.target.value)} onKeyDown={key} onBlur={add} placeholder={value.length ? '' : 'Type and press Enter'} />
    </div>
  );
};

const EntityPicker = ({ id, p, value, onChange, invalid }: { id: string; p: Schema; value?: string; onChange: (v: string) => void; invalid?: boolean }) => {
  const catalog = useApi(catalogApiRef);
  const filter = p['ui:options']?.catalogFilter;
  const entities = useAsync(async () => (await catalog.getEntities(filter ? { filter } : undefined)).items, [catalog, JSON.stringify(filter)]);
  const options = (entities.value ?? []).map(e => ({ ref: stringifyEntityRef(e), label: e.metadata.title ?? e.metadata.name }));
  return (
    <select id={id} className={`ssp-control${invalid ? ' is-invalid' : ''}`} value={value ?? ''} onChange={e => onChange(e.target.value)}>
      <option value="" disabled>
        {entities.loading ? 'Loading…' : options.length ? 'Choose…' : 'Nothing to choose from'}
      </option>
      {options.map(o => (
        <option key={o.ref} value={o.ref}>
          {o.label}
        </option>
      ))}
      {value && !options.some(o => o.ref === value) && <option value={value}>{value}</option>}
    </select>
  );
};

const Control = ({ id, p, value, onChange, invalid }: { id: string; p: Schema; value: any; onChange: (v: any) => void; invalid?: boolean }) => {
  const cls = `ssp-control${invalid ? ' is-invalid' : ''}`;
  if (p['ui:field'] === 'EntityPicker') return <EntityPicker id={id} p={p} value={value} onChange={onChange} invalid={invalid} />;
  if (p.type === 'boolean') {
    return (
      <label className="ssp-switch">
        <input id={id} type="checkbox" checked={!!value} onChange={e => onChange(e.target.checked)} />
        <span className="ssp-switch-track" />
        <span>{p.title ?? id}</span>
      </label>
    );
  }
  if (p.type === 'array') {
    const items = p.items ?? {};
    const v: string[] = Array.isArray(value) ? value : [];
    if (items.enum) {
      return (
        <div className="ssp-choices" role="group" aria-labelledby={id}>
          {items.enum.map((opt: string, i: number) => {
            const on = v.includes(opt);
            return (
              <label key={opt} className={`ssp-choice${on ? ' is-on' : ''}`}>
                <input type="checkbox" checked={on} onChange={() => onChange(on ? v.filter(x => x !== opt) : [...v, opt])} />
                <span>{items.enumNames?.[i] ?? opt}</span>
              </label>
            );
          })}
        </div>
      );
    }
    return <TagsInput id={id} value={v} onChange={onChange} invalid={invalid} />;
  }
  if (p.enum) {
    if (p.enum.length <= 4) {
      return (
        <div className="ssp-choices" role="radiogroup">
          {p.enum.map((opt: string, i: number) => (
            <label key={opt} className={`ssp-choice${value === opt ? ' is-on' : ''}`}>
              <input type="radio" name={id} checked={value === opt} onChange={() => onChange(opt)} />
              <span>{p.enumNames?.[i] ?? opt}</span>
            </label>
          ))}
        </div>
      );
    }
    return (
      <select id={id} className={cls} value={value ?? ''} onChange={e => onChange(e.target.value)}>
        <option value="" disabled>Choose…</option>
        {p.enum.map((opt: string, i: number) => (
          <option key={opt} value={opt}>{p.enumNames?.[i] ?? opt}</option>
        ))}
      </select>
    );
  }
  if (p.type === 'integer' || p.type === 'number') {
    return (
      <input
        id={id}
        type="number"
        className={`${cls} ssp-control-sm`}
        value={value ?? ''}
        min={p.minimum}
        max={p.maximum}
        onChange={e => onChange(e.target.value === '' ? undefined : Number(e.target.value))}
      />
    );
  }
  if (p['ui:widget'] === 'textarea') {
    const rows = p['ui:options']?.rows ?? 4;
    return (
      <textarea id={id} className={`${cls}${rows >= 10 ? ' is-code' : ''}`} rows={rows} spellCheck={rows < 10} value={value ?? ''} onChange={e => onChange(e.target.value)} />
    );
  }
  return <input id={id} className={cls} value={value ?? ''} autoFocus={!!p['ui:autofocus']} onChange={e => onChange(e.target.value)} autoComplete="off" />;
};

/** The fields of one step. */
export const SchemaForm = ({ schema, values, onChange, errors }: {
  schema: Schema; values: Values; onChange: (v: Values) => void; errors: Record<string, string>;
}) => {
  const { properties, required } = fieldsOf(schema, values);
  return (
    <div className="ssp-form">
      {Object.entries(properties).map(([k, p]) => (
        <Field key={k} id={`f-${k}`} p={p} required={required.includes(k)} error={errors[k]}>
          <Control id={`f-${k}`} p={p} value={values[k]} invalid={!!errors[k]} onChange={v => onChange(withDefaults(schema, { ...values, [k]: v }))} />
        </Field>
      ))}
    </div>
  );
};
