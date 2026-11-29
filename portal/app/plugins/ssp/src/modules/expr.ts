// Values in declarative views (ADR-014): `{a.b}` interpolation over the data and the slot context,
// `[type=X]` to pick a list item by a field, and small conditions for `when` and `filter`
// (`x != null`, `a == 'b'`, `&&`, `||`). No JavaScript from modules runs in the portal.

/** The value at a path: `a.b[0].c`, `status.conditions[type=Ready].status`. */
export function get(obj: any, path: string): any {
  if (!path) return obj;
  let cur = obj;
  const parts = path.match(/[^.[\]]+|\[[^\]]*\]/g) ?? [];
  for (const raw of parts) {
    if (cur === undefined || cur === null) return undefined;
    if (raw.startsWith('[')) {
      const inner = raw.slice(1, -1);
      if (/^\d+$/.test(inner)) {
        cur = cur[Number(inner)];
      } else {
        const [k, v] = inner.split('=');
        cur = Array.isArray(cur) ? cur.find(x => String(x?.[k]) === v) : undefined;
      }
    } else {
      cur = cur[raw];
    }
  }
  return cur;
}

/** `{field}` replaced by values; a template that is one `{field}` keeps the value's type. */
export function interpolate(template: string | undefined, scope: any): any {
  if (template === undefined || template === null) return undefined;
  const whole = /^\{([^{}]+)\}$/.exec(template);
  if (whole) return get(scope, whole[1].trim());
  return template.replace(/\{([^{}]+)\}/g, (_m, p) => {
    const v = get(scope, p.trim());
    return v === undefined || v === null ? '' : String(v);
  });
}

/** Path placeholders, URL-encoded (API paths in views). */
export function interpolatePath(template: string, scope: any): string {
  return template.replace(/\{([^{}]+)\}/g, (_m, p) => {
    const v = get(scope, p.trim());
    return v === undefined || v === null ? '' : encodeURIComponent(String(v));
  });
}

function literal(s: string, scope: any): any {
  const t = s.trim();
  if (t === 'null') return null;
  if (t === 'true') return true;
  if (t === 'false') return false;
  if (/^'.*'$/.test(t) || /^".*"$/.test(t)) return interpolate(t.slice(1, -1), scope);
  if (/^-?\d+(\.\d+)?$/.test(t)) return Number(t);
  const v = get(scope, t);
  return v === undefined ? null : v;
}

/** A condition: comparisons joined by && and ||; empty is true; anything unreadable is false. */
export function holds(condition: string | undefined, scope: any): boolean {
  if (!condition || !condition.trim()) return true;
  return condition.split('||').some(alt =>
    alt.split('&&').every(term => {
      const m = /^(.*?)(==|!=)(.*)$/.exec(term.trim());
      if (!m) return !!literal(term, scope);
      const a = literal(m[1], scope);
      const b = literal(m[3], scope);
      // eslint-disable-next-line eqeqeq
      return m[2] === '==' ? a == b : a != b;
    }),
  );
}
