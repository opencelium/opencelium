# Users: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Before task 1, the refactoring of plan decision 1 is merged as its own PR, outside this list.

## Task 1: feat(core): add the role member and protect the make of resources
- **Criteria:** US-01, US-02. **Status:** done

## Task 2: feat(core): give the short user list for the share screens
- **Criteria:** US-09. **Status:** done

## Task 3: feat(core): list and make OpenCelium users as an admin
- **Criteria:** US-03, US-04. **Status:** done

## Task 4: feat(core): change the email, roles and lock state of a user
- **Criteria:** US-05. **Status:** done

## Task 5: feat(core): reset the password and the TOTP data of a user
- **Criteria:** US-06, US-07
- **Read:** plan: Interfaces and contracts (the TOTP reset), decisions 3, 7; architecture: decisions 34, 35
- **Function:** An admin resets the password of a local OpenCelium user and gets a generated password 1 time. An admin also resets the TOTP data of an OpenCelium user.
- **Tests:** PasswordResetIntegrationTest, TotpResetIntegrationTest (full application)
- **Hand test:** 1. Log in as a local OpenCelium user with TOTP on. 2. As the admin, reset its password and its TOTP data. 3. Refresh the old session: expect 401. 4. Log in with the new password: expect the 2 tokens and no TOTP challenge.
- **Size:** approximately 200 lines
- **Depends on:** task 4
- **Status:** in work

## Task 6: feat(core): change the own password and email
- **Criteria:** US-08
- **Read:** plan: Modules and packages, Interfaces and contracts, decisions 2, 3; architecture: 3.4, decisions 18, 21
- **Function:** A local OpenCelium user changes its own password or email with its current password. A new password ends the other sessions of that OpenCelium user.
- **Tests:** PasswordRulesTest (unit), OwnAccountIntegrationTest (full application)
- **Hand test:** 1. Log in 2 times as a local OpenCelium user. 2. Change the password with a wrong current password: expect 400. 3. Change it with the correct one: expect 204. 4. Refresh the 2 sessions: the other session gets 401, the own session gets 200.
- **Size:** approximately 250 lines
- **Depends on:** task 4
- **Status:** open
