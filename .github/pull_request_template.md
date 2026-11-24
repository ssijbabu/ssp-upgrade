## What and why

<!-- One or two sentences. Link the plan day or KEP section. -->

## How it was tested

- [ ] `./mvnw verify`
- [ ] `./mvnw -Pe2e verify -pl e2e -am` (if behaviour on a cluster changed)
- [ ] `hack/update-crds.sh` (if an API type changed)

## Checklist

- [ ] No stored secrets, tokens or long-lived certificates (SR-5)
- [ ] No change to OCM itself (constraint C-1)
- [ ] Docs updated for anything a user can see
