# Authentication with TOTP: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: docs(architecture): record the TOTP challenge and the tenant secrets
- **Criteria:** none. The task records plan decisions 5, 6 and 7 in the architecture document.
- **Read:** plan: decisions 5, 6, 7, Definition of done; architecture: 3.4, 6.4, 6.5, 6.9, decisions 13, 14, 20, 21, 24, 25, 29, Open decisions
- **Function:** Section 7 of the architecture document has decisions 33 to 35 from the drafts of gate 2. The open-decision entry, the notes below decisions 20 and 24, and sections 3.4, 6.4, 6.5 and 6.9 agree with the 3 records.
- **Tests:** none, because the task changes documents only.
- **Hand test:** 1. Open section 7: decisions 33 to 35 are in the order that the reviewer selects. 2. In the record of plan decision 6, the reviewer confirms the reason on the 10 digits of a recovery code. 3. In the record of plan decision 7, the reviewer confirms the reason on 1 collection for the 2 owners. 4. Open the open decisions: the entry names only the collection of the tenant settings in the self-host mode. 5. Open sections 3.4, 6.4, 6.5 and 6.9: each section agrees with the 3 records.
- **Size:** approximately 0 lines of code and 90 lines of documents
- **Depends on:** nothing
- **Status:** open

## Task 2: feat(core): keep the secrets of a tenant under the DEK of the tenant
- **Criteria:** none. The task gives plan decision 7, the first part that the TOTP setup of task 3 uses.
- **Read:** plan: Modules and packages, decision 7, Interfaces and contracts (Collections), Risks; architecture: 6.5, 6.9, decisions 14, 15, 16, 17, 24, 25, the record of plan decision 7
- **Function:** The secret provider keeps a secret of the current tenant in the `tenant_secrets` collection through the tenant-document access, and makes the DEK of the tenant at its first secret. The build-rule permit names only the parts of the secret storage and of the DEK access that keep the data of the installation.
- **Tests:** MongoSecretStorageTest, DekAccessTest (additions); TenantSecretStorageTest (full application); BuildRulesTest (unit, additions)
- **Hand test:** 1. Start core on a new database, and complete the setup wizard. 2. Run `./gradlew :core:test --tests '*TenantSecretStorageTest'`: the tests pass. 3. Give the tenant part of the secret storage a field of the Mongo template. 4. Run `./gradlew :core:test --tests '*BuildRulesTest'`: the report names rule 5 and the tenant part.
- **Size:** approximately 180 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): start the TOTP setup of a local OpenCelium user
- **Criteria:** AT-01 (rules 1 and 2; the test of rule 3 is in task 4), AT-08
- **Read:** plan: Approach, Modules and packages, decisions 1, 2, 6, Interfaces and contracts, Test strategy; architecture: 6.5, 6.7, decisions 10, 13, 19, 21, 24, 30, the record of plan decision 6
- **Function:** A local OpenCelium user starts the TOTP setup and gets a TOTP secret and its otpauth URI. An OpenCelium user with an OIDC link or an LDAP link, and each OpenCelium user in the cloud mode, gets a refusal.
- **Tests:** Base32Test, TotpSecretsTest (unit); UserDocumentTest (unit, additions); TotpSetupEndpointTest, TotpCloudTest, TotpLogTest (full application)
- **Hand test:** 1. Start core, and log in as the default admin with curl. 2. Send `POST /api/auth/totp/setup`: the response holds a TOTP secret and an otpauth URI. 3. Add the TOTP secret to an authenticator app: the app shows a 6-digit TOTP code. 4. Send the setup again: the TOTP secret changes, and `tenant_secrets` holds 1 secret. 5. Log in as an OIDC OpenCelium user, and send the setup: the problem is `totp-not-available`.
- **Size:** approximately 330 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): turn on TOTP with a TOTP code and show the recovery codes
- **Criteria:** AT-01 (rule 3), AT-02, AT-09
- **Read:** plan: decisions 1, 2, 3, 6, Interfaces and contracts, Test strategy, Risks; architecture: decisions 13, 18, 19, 21, 24, 30, the record of plan decision 6
- **Function:** A local OpenCelium user confirms the TOTP setup with a TOTP code and gets the recovery codes, and the current OpenCelium user shows TOTP on. The PR adds the item of AT-09 to AU-05 in `docs/specs/authentication/spec.md`.
- **Tests:** TotpCodesTest, RecoveryCodesTest (unit); TotpConfirmEndpointTest (full application); TotpSetupEndpointTest, CurrentUserEndpointTest, TotpLogTest (full application, additions)
- **Hand test:** 1. Do the hand test of task 3 to step 3. 2. Send `POST /api/auth/totp/confirm` with a wrong TOTP code: the problem is `invalid-totp-code`. 3. Send the confirm with the TOTP code of the app: the response holds 10 recovery codes. 4. Send `GET /api/auth/me`: `totpOn` is true. 5. Send the setup again: the problem is `totp-on`.
- **Size:** approximately 260 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): ask for the TOTP code at the local login
- **Criteria:** AT-03, AT-04, AT-05 (rules 1 and 2; the test of rule 3 is in task 6)
- **Read:** plan: Approach, decisions 4, 5, Interfaces and contracts, Test strategy, Risks; architecture: 6.3, 6.7, decisions 10, 15, 16, 18, 19, 29, the record of plan decision 5
- **Function:** When TOTP is on, a login with the correct password gives a TOTP challenge, and the TOTP challenge with a correct TOTP code gives a session. The PR adds the exception of AT-03 to AU-01 in `docs/specs/authentication/spec.md`, and `docs/security/README.md` shows the TOTP step.
- **Tests:** TotpLoginTest, TotpChallengeIndexesTest (full application); LoginEndpointTest, TotpLogTest (full application, additions)
- **Hand test:** 1. Turn on TOTP for the default admin as in task 4. 2. Log in as the default admin: the response holds a TOTP challenge and no session JWT. 3. Send `POST /api/auth/totp/login` with a wrong TOTP code: the problem is `invalid-totp-code`. 4. Send the TOTP challenge with the TOTP code of the app: the response holds a session JWT. 5. Send the same TOTP challenge again: the problem is `totp-challenge-ended`.
- **Size:** approximately 340 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): add the recovery codes and the TOTP block to the TOTP login
- **Criteria:** AT-05 (rule 3), AT-06
- **Read:** plan: decisions 2, 3, 5, Interfaces and contracts (Runtime setting), Risks; architecture: 6.4, decisions 13, 20, 24, 30, the records of plan decisions 5 and 6
- **Function:** A TOTP challenge with an unused recovery code gives a session. Too many wrong codes start the TOTP block of the spec, and an installation admin changes its limit with the setting `totp.max-wrong-codes`.
- **Tests:** TotpBlockTest (unit); TotpRecoveryLoginTest (full application); TotpLoginTest, SettingsEndpointTest, TotpLogTest (full application, additions)
- **Hand test:** 1. Turn on TOTP as in task 4, and log in with the password to get a TOTP challenge. 2. Send `POST /api/auth/totp/login` with a recovery code: the response holds a session JWT. 3. Send the same recovery code with a new TOTP challenge: the problem is `invalid-totp-code`. 4. Set `totp.max-wrong-codes` to 2 with `PATCH /api/settings`. 5. Send 2 wrong TOTP codes and then a correct TOTP code: the last 2 responses are `totp-blocked`.
- **Size:** approximately 220 lines
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(core): turn off TOTP of a local OpenCelium user
- **Criteria:** AT-07
- **Read:** plan: decisions 2, 3, Interfaces and contracts, Risks; architecture: decisions 13, 19, 24, 30, the record of plan decision 6
- **Function:** A local OpenCelium user turns off TOTP with the password and a TOTP code or a recovery code, and core deletes the TOTP data. A wrong value counts for the TOTP block.
- **Tests:** TotpDisableEndpointTest (full application); TotpLogTest (full application, additions)
- **Hand test:** 1. Turn on TOTP as in task 4, and log in with the password and a TOTP code. 2. Send `POST /api/auth/totp/disable` with the password and a wrong TOTP code: the problem is `invalid-credentials`. 3. Send it with the password and a recovery code. 4. Send `GET /api/auth/me`: `totpOn` is false, and `tenant_secrets` holds no secret. 5. Log in with the password: the response holds a session JWT.
- **Size:** approximately 170 lines
- **Depends on:** task 6
- **Status:** open
