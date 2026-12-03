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
- **Criteria:** AL-07 (the total wait), AL-08
- **Read:** plan: Interfaces and contracts, Risks; architecture: decisions 18, 19
- **Function:** An LDAP login to LDAP servers that do not answer ends at the total wait of the spec. A locked LDAP OpenCelium user, and a new LDAP OpenCelium user with a taken username or email, get no session.
- **Tests:** LdapClientTest (additions); LdapLoginTest, LdapUserLookupTest (full application, additions)
- **Hand test:** 1. Lock `jdoe` in the users collection with `mongosh`. 2. Log in as `jdoe`: the response is `user-locked`; with a wrong password, `invalid-credentials`. 3. Set the email of the default admin to the email of the OpenLDAP account `asmith`. 4. Log in as `asmith`: the response is `email-taken` with the status code 409.
- **Size:** approximately 150 lines
- **Depends on:** task 3
- **Status:** in work
