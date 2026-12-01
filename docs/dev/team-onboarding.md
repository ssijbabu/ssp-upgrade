# Onboarding more teams (plan week 24)

For the platform team, when teams two and three join after the pilot.

| Step | Who | Done when |
|---|---|---|
| Entra groups for the team (`sg-<team>-dev`) and its Operators' approval group | Identity team | Groups exist |
| Clusters: the team's `dv`/`te` clusters in `fleet/np/`, `pr` clusters in `fleet/pr/`; or places on `shared-te` | Platform engineer | Clusters Ready |
| Applications in `fleet/np/` and `fleet/pr/` | Platform engineer, Operator for `pr` | Ready on both hubs |
| Training: the [walkthrough](../guides/walkthrough.md), endpoints, dependencies, resources, alerts | Platform team | One release in `te` |
| First production release through `releases-pr` | Team, Operator | `pr` binding Ready |
| Capacity review for `pr` | Operators | Quotas and cluster sizes agreed |

Shared clusters: two teams on `shared-te` are isolated by namespace, network policy, quota and
their executors. `SharedClusterIT` checks this on every pull request.

Known gap: klusterlets still register with OCM's bootstrap token flow (render-auto, short-lived)
and one-hour certificates. Moving them to SPIFFE identities waits for the OCM release that
supports it ([OCM tracking](ocm-tracking.md)).
