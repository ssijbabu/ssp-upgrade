# ADR-003: Interfaces and portal sign-in

- **Status:** Accepted (plan week 1, day 5)

## Decision

- **Git is the interface for changes.** `kubectl ssp` and the Backstage plugins open pull requests; they never write cluster requests to the hub. The admission webhook enforces this.
- **`kubectl ssp`** is Java (Picocli), built as a GraalVM native binary for releases and as a runnable jar for development. It uses the user's kubeconfig to read the hub and the user's own Git login to open pull requests (GitHub through `gh`, Gitea through its API). There is no platform bot credential.
- **Backstage plugins** are TypeScript, in `backstage/` of this repository until the portal work moves to its own `ssp-backstage` repository. The backend calls the hub as the signed-in user (impersonation), never as a shared account. Sign-in is Entra ID in shared environments and a local OIDC provider (Dex) in kind.

## Consequences

- Every change has a pull request with an author and a reviewer.
- Read access for teams is Kubernetes RBAC on the hub; the portal adds no permission model of its own.
