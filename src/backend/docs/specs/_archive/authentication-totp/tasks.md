# Authentication with TOTP: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: docs(architecture): record the TOTP challenge and the tenant secrets
- **Criteria:** none. **Status:** done

## Task 2: feat(core): keep the secrets of a tenant under the DEK of the tenant
- **Criteria:** none. **Status:** done

## Task 3: feat(core): start the TOTP setup of a local OpenCelium user
- **Criteria:** AT-01 (rules 1 and 2), AT-08. **Status:** done

## Task 4: feat(core): turn on TOTP with a TOTP code and show the recovery codes
- **Criteria:** AT-01 (rule 3), AT-02, AT-09. **Status:** done

## Task 5: feat(core): ask for the TOTP code at the local login
- **Criteria:** AT-03, AT-04, AT-05 (rules 1 and 2). **Status:** done

## Task 6: feat(core): add the recovery codes and the TOTP block to the TOTP login
- **Criteria:** AT-05 (rule 3), AT-06. **Status:** done

## Task 7: feat(core): turn off TOTP of a local OpenCelium user
- **Criteria:** AT-07. **Status:** done
