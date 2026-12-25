# Workflows: the start of a run: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

No engine executes a run in this feature. Thus a correct run stays `waiting` and shows `start-too-late` after its wait. For a short hand test, set `runs.max-wait-minutes` to 1.

From task 4, an example test helps with the hand tests, because a person cannot read an encrypted job message. It starts a workflow and prints its job message before and after the open. The command `./gradlew :core:test --tests "*JobMessageExampleTest" --info` shows what it prints.

## Task 1: feat(core): start a workflow and read its run
- **Criteria:** WRS-01, WRS-02, WRS-06. **Status:** done

## Task 2: feat(core): refuse a run that the owner cannot do
- **Criteria:** WRS-03 (the connectors, the missing value), WRS-04, WRS-05. **Status:** done

## Task 3: feat(core): make the keys of the job messages at the start
- **Criteria:** WRS-08, WRS-09 (the 2 key pairs). **Status:** done

## Task 4: feat(execution): give the engine a signed job message
- **Criteria:** WRS-08 (the key of a run), WRS-09. **Status:** done

## Task 5: feat(core): add the connectors to the job message
- **Criteria:** WRS-08 (no secret of a connector in the job message)
- **Read:** plan: Modules and packages, Interfaces and contracts (the bytes of a job message, the data of a run); architecture: 3.4, 6.5, decisions 33, 39, 44, 46, 50, 52, 53, 62, 73
- **Function:** The job message holds the data of each connector of the workflow without its secrets, and the invoker operation of each `operation` node.
- **Tests:** JobMessageFormTest (unit, `common.transport`); JobMessageConnectorIntegrationTest, JobMessageExampleTest (full application, `core.dispatch`)
- **Hand test:** 1. Run the example test with a connector; expect its values, addresses, proxy and authentication steps. 2. Search the opened data for the password and the proxy password; expect nothing.
- **Size:** approximately 450 lines
- **Depends on:** tasks 2, 4
- **Status:** in work

## Task 5a: feat(core): add the secrets of the connectors to the job message
- **Criteria:** WRS-08 (the ciphertexts of the `protected` items and of the proxy password)
- **Read:** plan: Modules and packages, Interfaces and contracts (the secrets, the data of a run), decision 7; architecture: 3.4, 6.5, decisions 14, 33, 44, 46, 50, 52, 53, 73
- **Function:** The job message holds each secret of a connector as a ciphertext. A run whose data core cannot read fails with `data-not-readable`.
- **Tests:** RunSecretsTest (unit, `core.secrets.run`); RunSecretCipherTest (unit, `execution.secrets`); SecretPlaceTest, JobMessageFormTest (unit, `common.transport`); JobMessageConnectorIntegrationTest, JobMessageSecretLogTest, JobMessageExampleTest (full application, `core.dispatch`)
- **Hand test:** 1. Run the example test with a connector; expect a ciphertext for the password. 2. Decrypt that ciphertext in the example test; expect the password. 3. Damage the stored secret and start; expect `data-not-readable`. 4. Search the application log for the password; expect nothing.
- **Size:** approximately 350 lines
- **Depends on:** task 5
- **Status:** open

## Task 6: feat(core): add the global variables to the job message
- **Criteria:** WRS-03 (a global variable), WRS-08 (a secret global variable, the global proxy)
- **Read:** plan: Interfaces and contracts (the secrets, the data of a run), Risks, decision 7; architecture: 3.4, decisions 52, 63, 64, 65, 73, 76
- **Function:** The run record names a global variable that the owner or the workflow cannot use. The job message holds the value of each global variable of the workflow, and the global proxy for the raw request nodes.
- **Tests:** RunGlobalVariableIntegrationTest, JobMessageGlobalVariableIntegrationTest, JobMessageSecretLogTest, JobMessageExampleTest (full application, `core.dispatch`)
- **Hand test:** 1. Use a global variable without `execute` for the owner; expect `global-variable-not-usable`. 2. Give it a workflow limit without this workflow; expect the same code. 3. Run the example test with a global variable of 34 digits; expect the same number. 4. Use a secret global variable; expect a ciphertext and its addresses. 5. Set a global proxy; expect it in the opened data.
- **Size:** approximately 350 lines
- **Depends on:** task 5a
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
