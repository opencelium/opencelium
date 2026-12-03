# Authentication with LDAP: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep the LDAP configuration in the settings API
- **Criteria:** AL-01, AL-09. **Status:** done

## Task 2: feat(core): bind to the LDAP server at a save of the LDAP configuration
- **Criteria:** AL-01 (rule 2). **Status:** done

## Task 3: feat(core): log in with the account of the LDAP directory
- **Criteria:** AL-02, AL-03, AL-04, AL-05, AL-06, AL-07 (no LDAP server that answers), AL-09 (the login). **Status:** done

## Task 4: feat(core): add the total wait and the user checks to the LDAP login
- **Criteria:** AL-07 (the total wait), AL-08. **Status:** done
