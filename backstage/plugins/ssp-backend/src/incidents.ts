/**
 * Incidents (plan week 23): Alertmanager's firing alerts become Warning events "Incident" on the
 * component's release binding, with the message "<alertname> (<severity>): <summary>".
 */
export type Incident = {
  application: string;
  binding: string;
  alert: string;
  severity: string;
  summary: string;
  count: number;
  firstSeen?: string;
  lastSeen?: string;
};

/** Pure: events to incidents, newest first. */
export function incidents(events: any[]): Incident[] {
  return events
    .map(e => {
      const m = /^(\S+) \(([^)]*)\): ([\s\S]*)$/.exec(String(e.message ?? ''));
      return {
        application: String(e.metadata?.namespace ?? e.involvedObject?.namespace ?? '').replace(/^app-/, ''),
        binding: e.involvedObject?.name ?? '',
        alert: m ? m[1] : 'Incident',
        severity: m ? m[2] : 'warning',
        summary: m ? m[3] : String(e.message ?? ''),
        count: e.count ?? e.series?.count ?? 1,
        firstSeen: e.firstTimestamp ?? e.eventTime ?? e.metadata?.creationTimestamp,
        lastSeen: e.lastTimestamp ?? e.series?.lastObservedTime ?? e.eventTime ?? e.metadata?.creationTimestamp,
      } as Incident;
    })
    .sort((a, b) => String(b.lastSeen ?? '').localeCompare(String(a.lastSeen ?? '')));
}
