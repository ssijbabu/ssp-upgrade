# Cut-over to core and modules

The scripts of `ssp-upgrade/plan/migration/cutover.md`, one per step, each safe to rerun. Run them
in order on a rehearsal copy first (`hack/restore.sh` of a fresh `hack/backup.sh`), then on the hub.

| Step | Script | Way back |
|---|---|---|
| 0 | `00-backup.sh <dir>` | — |
| 1 | `01-core.sh` | `undo-core.sh` |
| 3 | `03-module.sh <name>` (in dependency order, `order.txt`) | `undo-module.sh <name>` |
| 4 | `04-migrate.sh <checkout>...` | the jobs are idempotent; v1beta1 fields stay readable |
| 5 | `05-storage.sh` | `undo-storage.sh` |
| 6 | (included in 01: the core image replaces the controllers) | `undo-core.sh` |
| 7 | `07-legacy.sh` | re-apply `config/crd-legacy` |

On the pr hub every step is a pull request an Operator approves: run the scripts with
`--print` to get the change instead of applying it.
