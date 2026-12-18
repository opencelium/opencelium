# Role mapping at login: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): set the roles of ldap and oidc logins from role mapping
- **Criteria:** ARM-01, ARM-02, ARM-03, ARM-04, ARM-05, ARM-06, ARM-07, ARM-08, ARM-09. **Status:** done
- **Size:** above 700 lines, the reviewer decides. The reviewer merged the 4 tasks of the feature into this task, and the review added the security repairs of the group comparison. The reviewer accepted the size.
