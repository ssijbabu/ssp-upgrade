# releases-pr (fixture)

What runs in production (plan week 12). Only `kubectl ssp release export` writes here, through
pull requests; an Operator approves every one (code owners), and `pr-hub` applies only merges
signed by the Git host (`GitRepository.spec.verify`).

```
apps/<application>/releases/<release>.yaml   exported ComponentRelease (frozen; rebuilt in production)
apps/<application>/bindings/<component>-pr.yaml   the pr ReleaseBinding, pinned to a release
apps/<application>/evidence/<release>.md   what the Operator reviewed
```

Rollback is a revert pull request, with the same approval.
