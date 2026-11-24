/**
 * Rollback from the portal: back to the release an environment ran before the current one, as a
 * pull request like every other change. dv and te: to the application's repository (the binding is
 * pinned to the previous release). Production: to releases-pr, approved by an Operator; the previous
 * release is exported there already, so production finds it (and its rebuilt image) as before.
 */

/** The release a binding runs now: what the controller reports, else what Git pins. */
export function currentRelease(b: any): string | undefined {
  return b?.status?.release ?? b?.spec?.release;
}

/**
 * The release the binding ran before the current one, from status.history (oldest first, one entry
 * per change of release). Undefined when there is none: a first release, or no history yet.
 */
export function previousRelease(b: any): { release: string; since?: string } | undefined {
  const current = currentRelease(b);
  const history: { release?: string; since?: string }[] = b?.status?.history ?? [];
  let i = history.length - 1;
  // The newest entries are the current release (normally just the last one).
  while (i >= 0 && history[i]?.release === current) i--;
  const prev = i >= 0 ? history[i] : undefined;
  return prev?.release ? { release: prev.release, since: prev.since } : undefined;
}

/** The pull request's description: what changes, and how it is undone. */
export function rollbackBody(opts: { component: string; environment: string; from?: string; to: string; since?: string; production: boolean; follows?: boolean }): string {
  const lines = [
    `Rolls ${opts.component} in ${opts.environment} back from ${opts.from ?? 'the current release'} to ${opts.to}` +
      (opts.since ? `, which ran there from ${opts.since}.` : '.'),
    '',
  ];
  if (opts.production) {
    lines.push(
      `${opts.to} was exported to production before (apps/<application>/releases/${opts.to}.yaml), so production rebuilds`,
      'nothing new: it runs the release it ran before. An Operator approves this pull request like any export.',
    );
  } else {
    lines.push(`The binding is pinned to ${opts.to}.`);
    if (opts.follows) {
      lines.push(`${opts.environment} followed the latest release; it no longer does until spec.release is removed again.`);
    }
  }
  lines.push('', 'To undo: revert this pull request. Opened from Backstage.');
  return lines.join('\n');
}
