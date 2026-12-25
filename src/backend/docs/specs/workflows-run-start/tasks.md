# Workflows: the start of a run: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

No engine executes a run in this feature. Thus a correct run stays `waiting` and shows `start-too-late` after its wait. For a short hand test, set `runs.max-wait-minutes` to 1.

From task 4, an example test helps with the hand tests, because a person cannot read an encrypted job message. It starts a workflow and prints its job message before and after the open. The command `./gradlew :core:test --tests "*JobMessageExampleTest" --info` shows what it prints.

## Task 1: feat(core): start a workflow and read its run
- **Criteria:** WRS-01, WRS-02, WRS-06
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints, the run record, the data of a run, the settings), decisions 1, 2; architecture: 3.4, 6.3, 6.4, decisions 15, 16, 19, 20, 24, 41, 43, 70
- **Function:** An OpenCelium user starts a workflow and reads the run record. The run fails at its latest start time, also after a restart of core.
- **Tests:** RunStartIntegrationTest (full application, `core.trigger`); RunReadIntegrationTest, RunWaitIntegrationTest (full application, `core.monitoring`); RunLimitSettingsIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Start a workflow as its owner; expect 201 and `waiting`. 2. Read the run; expect the same fields. 3. Start it with only `view`; expect 403, and without access 404. 4. Set `runs.max-wait-minutes` to 1 and start again. 5. Restart core and read the run after 1 minute; expect `start-too-late`.
- **Size:** approximately 500 lines, above the target: 3 new packages and the descriptions of 2 endpoints. The start without the read has no hand test.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): refuse a run that the owner cannot do
- **Criteria:** WRS-03 (the connectors, the missing value), WRS-04, WRS-05
- **Read:** plan: Interfaces and contracts (the data of a run), Test strategy; architecture: 3.4, decisions 36, 41, 44, 48, 56, 59, 60, 62, 70
- **Function:** The run record names each node whose connector the owner cannot use, and each missing required value. A run of a locked owner fails.
- **Tests:** RunOwnerTest (unit, `core.authz`); RunCheckIntegrationTest, RunOwnerIntegrationTest (full application, `core.dispatch`); FeatureBoundariesTest (unit, `core`)
- **Hand test:** 1. Take `execute` on 2 connectors from the owner and start; expect 2 errors with their aliases. 2. Give the owner the role `ADMIN`; expect `waiting`. 3. Remove a required value of a connector; expect `values-missing` with the item name. 4. Lock the owner and start as another OpenCelium user; expect `owner-locked`.
- **Size:** approximately 400 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): make the keys of the job messages at the start
- **Criteria:** WRS-08, WRS-09 (the 2 key pairs)
- **Read:** plan: Interfaces and contracts (the keys, the build rules), decisions 5, 6; architecture: 4.1, 6.5, 6.9, decisions 14, 17, 21, 73, 77, 79
- **Function:** Core makes its 2 key pairs at the first start and reads them at each later start. A private key that core cannot decrypt stops the start with a clear report.
- **Tests:** JobMessageKeysLoaderTest, JobMessageKeyCipherTest (full application and unit, `core.secrets.keys`); BuildRulesTest (unit, `core`)
- **Hand test:** 1. Start core on an empty database; expect 1 log line for the new key pairs. 2. Restart core; expect no new key pair. 3. Read `job_message_keys` in the database; expect no private key in plaintext. 4. Change 1 byte of a ciphertext and restart; expect `APPLICATION FAILED TO START` with the reason.
- **Size:** approximately 300 lines
- **Depends on:** nothing
- **Status:** open

## Task 4: feat(execution): give the engine a signed job message
- **Criteria:** WRS-08 (the key of a run), WRS-09
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the bytes of a job message, the transport SPI, the keys, the build rules), Risks, decisions 4, 5, 8; architecture: 3.2, 3.3, 5.1, 6.2, 6.9, decisions 3, 4, 21, 73, 75, 77, 78, 79; execution-engine-arch: sections 2, 3
- **Function:** Each start gives the engine 1 compressed, encrypted and signed job message. It holds the workflow, its applied settings and the limits of the run. The run record of a refused job message shows `failed`. The worker starts without a run intake.
- **Tests:** JobMessageFormTest (unit, `common.transport`); JobMessageOpenTest (unit, `execution.secrets`); RunIntakeTest (unit, `execution.engine`); JobMessageSealTest (unit, `core.secrets.run`); JobMessageRefusalIntegrationTest, JobMessageExampleTest (full application, `core.dispatch`); BuildRulesTest (unit, `execution`); WorkerApplicationTest (`worker`)
- **Hand test:** 1. Run the example test; expect a readable format number and run ID, and unreadable data. 2. Read the opened data; expect each node, the settings and the limits. 3. Run it again; expect another key and other bytes. 4. Change 1 byte before the open; expect `job-message-refused` in the run record.
- **Size:** approximately 550 lines, above the target: the seal and the open need each other for a hand test.
- **Depends on:** tasks 1, 3
- **Status:** open

## Task 5: feat(core): add the connectors to the job message
- **Criteria:** WRS-08 (the `protected` items, the proxy password)
- **Read:** plan: Modules and packages, Interfaces and contracts (the secrets, the data of a run), decision 7; architecture: 3.4, 6.5, decisions 14, 33, 39, 44, 46, 50, 52, 53, 62, 73
- **Function:** The job message holds the data of each connector of the workflow, and its secrets only as ciphertexts. A run whose data core cannot read fails with `data-not-readable`.
- **Tests:** RunSecretsTest (unit, `core.secrets.run`); JobMessageConnectorIntegrationTest, JobMessageSecretLogTest, JobMessageExampleTest (full application, `core.dispatch`)
- **Hand test:** 1. Run the example test with a connector; expect its values, addresses, proxy and authentication steps. 2. Search the opened data for the password; expect only a ciphertext. 3. Decrypt that ciphertext in the example test; expect the password. 4. Damage the stored secret and start; expect `data-not-readable`. 5. Search the application log for the password; expect nothing.
- **Size:** approximately 400 lines
- **Depends on:** tasks 2, 4
- **Status:** open

## Task 6: feat(core): add the global variables to the job message
- **Criteria:** WRS-03 (a global variable), WRS-08 (a secret global variable, the global proxy)
- **Read:** plan: Interfaces and contracts (the secrets, the data of a run), Risks, decision 7; architecture: 3.4, decisions 52, 63, 64, 65, 73, 76
- **Function:** The run record names a global variable that the owner or the workflow cannot use. The job message holds the value of each global variable of the workflow, and the global proxy for the raw request nodes.
- **Tests:** RunGlobalVariableIntegrationTest, JobMessageGlobalVariableIntegrationTest, JobMessageSecretLogTest, JobMessageExampleTest (full application, `core.dispatch`)
- **Hand test:** 1. Use a global variable without `execute` for the owner; expect `global-variable-not-usable`. 2. Give it a workflow limit without this workflow; expect the same code. 3. Run the example test with a global variable of 34 digits; expect the same number. 4. Use a secret global variable; expect a ciphertext and its addresses. 5. Set a global proxy; expect it in the opened data.
- **Size:** approximately 350 lines
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(core): limit the job messages of the waiting runs
- **Criteria:** WRS-07
- **Read:** plan: Interfaces and contracts (the transport SPI, the settings), Risks, decision 3; architecture: 5.3, 6.4, decisions 4, 13, 20, 24, 73
- **Function:** A start above a size limit fails with the setting key and the limit. A broker connection in the settings gives `transport-not-available`, and core does not use its own engine.
- **Tests:** WaitingRunsTest (unit, `core.dispatch`); JobMessageLimitIntegrationTest, RunTransportIntegrationTest, RunLimitSettingsIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Set `runs.max-job-message-size-mb` to 1 and start a workflow with 2 MB of random text; expect `job-message-too-large`. 2. Set it to 15 and `runs.max-waiting-size-mb` to 10. 3. Start a workflow with 4 MB of random text 5 times; expect `too-many-waiting` for the last run. 4. Set `broker.host`; expect `transport-not-available`. 5. Remove it and restart core; expect `waiting`.
- **Size:** approximately 250 lines
- **Depends on:** task 4
- **Status:** open
