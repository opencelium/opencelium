# Users: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Before task 1, the refactoring of plan decision 1 is merged as its own PR, outside this list.

## Task 1: feat(core): add the role member and protect the make of resources
- **Criteria:** US-01, US-02
- **Read:** plan: Interfaces and contracts (the roles), decision 1; architecture: 3.4, 6.7, decisions 10, 22, 41
- **Function:** An OpenCelium user without a role gets 403 on the make of an invoker or a connector. A new LDAP or OIDC OpenCelium user gets the role `MEMBER`. The PR adds the roles record to section 7 and changes the LDAP and OIDC specs and `docs/security/README.md`.
- **Tests:** MemberTest (unit), InvokerMakeRoleTest, ConnectorMakeRoleTest, DefaultRoleIntegrationTest (full application)
- **Hand test:** 1. Start core with the LDAP hand-test kit. 2. Log in with a new LDAP account and make an invoker: expect 201. 3. Remove the roles of that OpenCelium user in the database, and log in again. 4. Make an invoker with the new session JWT: expect 403 `access-denied`.
- **Size:** approximately 150 lines
- **Depends on:** the refactoring of plan decision 1
- **Status:** in work

## Task 2: feat(core): give the short user list for the share screens
- **Criteria:** US-09
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints); architecture: 3.4, decisions 22, 42
- **Function:** Each OpenCelium user with a session JWT reads the short user list of its tenant.
- **Tests:** ShortUserListIntegrationTest (full application)
- **Hand test:** 1. Start core and log in as the admin. 2. Read the short user list with the session JWT. 3. Expect the user ID, the username and the icon fingerprint of each OpenCelium user, and no other field.
- **Size:** approximately 120 lines
- **Depends on:** the refactoring of plan decision 1
- **Status:** open

## Task 3: feat(core): list and make OpenCelium users as an admin
- **Criteria:** US-03, US-04
- **Read:** plan: Interfaces and contracts, decisions 1, 4, 7; architecture: 6.4, decisions 13, 19, 21, 22, 23
- **Function:** An admin lists the OpenCelium users and makes a local OpenCelium user, whose generated password the response shows 1 time. The PR adds the records of plan decisions 3, 4 and 7 to section 7.
- **Tests:** StoredTenantAdminTest, UsernameRulesTest, GeneratedPasswordTest (unit), UserListIntegrationTest, UserMakeIntegrationTest (full application)
- **Hand test:** 1. Start core and log in as the admin. 2. Make an OpenCelium user: expect 201, the role `MEMBER` and a generated password. 3. Log in with that username and password: expect 200. 4. Make it again: expect 409 `username-taken`. 5. List the OpenCelium users with its session JWT: expect 403.
- **Size:** approximately 380 lines
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): change the email, roles and lock state of a user
- **Criteria:** US-05
- **Read:** plan: Interfaces and contracts, decisions 3, 5, 6; architecture: decisions 15, 16, 18, 36
- **Function:** An admin changes the email, the roles or the lock state of an OpenCelium user. A lock ends each session of that OpenCelium user, and core writes 1 log line for each change.
- **Tests:** UserChangeIntegrationTest, LastAdminRuleIntegrationTest (full application), SessionEndIntegrationTest (full application)
- **Hand test:** 1. As the admin, make a second admin and log in as it. 2. Lock the second admin. 3. Refresh its session: expect 401. 4. Lock the first admin: expect 409 `last-admin`. 5. Look at the log: 1 line for each change.
- **Size:** approximately 300 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): reset the password and the TOTP data of a user
- **Criteria:** US-06, US-07
- **Read:** plan: Interfaces and contracts (the TOTP reset), decisions 3, 7; architecture: decisions 34, 35
- **Function:** An admin resets the password of a local OpenCelium user and gets a generated password 1 time. An admin also resets the TOTP data of an OpenCelium user.
- **Tests:** PasswordResetIntegrationTest, TotpResetIntegrationTest (full application)
- **Hand test:** 1. Log in as a local OpenCelium user with TOTP on. 2. As the admin, reset its password and its TOTP data. 3. Refresh the old session: expect 401. 4. Log in with the new password: expect the 2 tokens and no TOTP challenge.
- **Size:** approximately 200 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): change the own password and email
- **Criteria:** US-08
- **Read:** plan: Modules and packages, Interfaces and contracts, decisions 2, 3; architecture: 3.4, decisions 18, 21
- **Function:** A local OpenCelium user changes its own password or email with its current password. A new password ends the other sessions of that OpenCelium user.
- **Tests:** PasswordRulesTest (unit), OwnAccountIntegrationTest (full application)
- **Hand test:** 1. Log in 2 times as a local OpenCelium user. 2. Change the password with a wrong current password: expect 400. 3. Change it with the correct one: expect 204. 4. Refresh the 2 sessions: the other session gets 401, the own session gets 200.
- **Size:** approximately 250 lines
- **Depends on:** task 4
- **Status:** open
