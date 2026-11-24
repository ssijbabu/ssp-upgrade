# Pilot checklist (plan week 15)

For the platform team running the pilot with the first real application.

| Day | Check | Done when |
|---|---|---|
| 71 | Types and traits the pilot needs exist in `platform` | `kubectl ssp render` shows the expected objects |
| 71 | Application onboarded in `fleet-np` and `fleet-pr` | Ready in both hubs |
| 72 | Pilot in dv; gaps fixed or recorded | Binding Ready on every dv cluster |
| 72 | Logs and metrics reachable | Fleet gauges on `/q/metrics`; the team can read its pods' logs |
| 73 | Promoted to te; te clusters have capacity | `te` binding Ready; quota headroom > 30 % |
| 74 | Exported; Operator approved; rebuilt; running in pr | `pr` binding Ready, `status.rebuild.reproducible` recorded |
| 75 | Retro: findings triaged into alpha or beta | Issues filed with a milestone |

Record the walkthrough ([guide](../guides/walkthrough.md)) on day 74 for the next teams.
