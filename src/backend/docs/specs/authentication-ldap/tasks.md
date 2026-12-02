# Authentication with LDAP: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep the LDAP configuration in the settings API
- **Criteria:** AL-01, AL-09. **Status:** done

## Task 2: feat(core): bind to the LDAP server at a save of the LDAP configuration
- **Criteria:** AL-01 (rule 2)
- **Read:** plan: decisions 1, 4, 5, Interfaces and contracts, Risks; architecture: decisions 13, 23, 24, 30, 31, 32
- **Function:** A save of the LDAP configuration binds to the LDAP server with the bind DN and the bind password of the change. A refused bind and an LDAP server that does not answer stop the save, each with its own problem.
- **Tests:** LdapClientTest (integration without Spring, on the fakes FakeLdapDirectory and SilentLdapServer); SettingsServiceRuleTest (unit, additions); LdapDirectoriesEndpointTest (full application, additions)
- **Hand test:** 1. Start an OpenLDAP container with a bind DN and a bind password. 2. Save the LDAP configuration with the correct bind password: the response is 200. 3. Save it with a wrong bind password: the problem is `ldap-bind-refused`. 4. Run `nc -lk 1389`, and save `ldap://localhost:1389` with the plain-LDAP option and a timeout of 2. 5. The problem is `no-ldap-server` after approximately 2 seconds, and a read shows the configuration of step 2.
- **Size:** approximately 330 lines
- **Depends on:** task 1
- **Status:** in work

## Task 3: feat(core): log in with the account of the LDAP directory
- **Criteria:** AL-02, AL-03, AL-04, AL-05, AL-06, AL-07 (no LDAP server that answers; the test of the total wait is in task 4), AL-09 (the login)
- **Read:** plan: Approach, Modules and packages, decisions 6, 7, Interfaces and contracts, Test strategy, Risks; architecture: 6.3, 6.7, decisions 10, 15, 16, 18, 19, 25
- **Function:** A person logs in on the login endpoint with the username and the LDAP password of an LDAP account, and gets a session. Core makes the LDAP OpenCelium user at the first LDAP login, and `docs/security/README.md` shows the LDAP login.
- **Tests:** LdapClientTest (additions); LoginStrategiesTest (unit, additions); LdapUserLookupTest, UserIndexesTest (full application, additions); LdapLoginTest, LdapLoginLogTest (full application); LdapCloudTest (additions)
- **Hand test:** 1. Save the LDAP configuration of task 2, with the OpenLDAP account `jdoe`. 2. Log in as `jdoe` with the LDAP password: the response holds a session JWT. 3. Log in as `jdoe` again: the response holds a session JWT, and MongoDB has 1 OpenCelium user `jdoe`. 4. Log in as `jdoe` with a wrong password: the response is `invalid-credentials`. 5. Stop the OpenLDAP container: `jdoe` gets `ldap-unavailable`, and the default admin gets a session JWT.
- **Size:** approximately 480 lines, above the target of 400. No seam of the plan gives 2 PRs that a person can hand-test: a new LDAP OpenCelium user logs in again only through its LDAP link.
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): add the total wait and the user checks to the LDAP login
- **Criteria:** AL-07 (the total wait), AL-08
- **Read:** plan: Interfaces and contracts, Risks; architecture: decisions 18, 19
- **Function:** An LDAP login to LDAP servers that do not answer ends at the total wait of the spec. A locked LDAP OpenCelium user, and a new LDAP OpenCelium user with a taken username or email, get no session.
- **Tests:** LdapClientTest (additions); LdapLoginTest, LdapUserLookupTest (full application, additions)
- **Hand test:** 1. Lock `jdoe` in the users collection with `mongosh`. 2. Log in as `jdoe`: the response is `user-locked`; with a wrong password, `invalid-credentials`. 3. Set the email of the default admin to the email of the OpenLDAP account `asmith`. 4. Log in as `asmith`: the response is `email-taken` with the status code 409.
- **Size:** approximately 150 lines
- **Depends on:** task 3
- **Status:** open
