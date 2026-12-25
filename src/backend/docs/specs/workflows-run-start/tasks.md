# Workflows: the start of a run: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

The engine executes only a run whose nodes are all `request` nodes, without a global variable and in a tenant without a global proxy. Each other correct run stays `waiting` and shows `start-too-late` after its wait. For a short hand test, set `runs.max-wait-minutes` to 1.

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
- **Criteria:** WRS-08 (no secret of a connector in the job message), WRS-07 (the data before the compression). **Status:** done

## Task 5a: feat(core): add the secrets of the connectors to the job message
- **Criteria:** WRS-08 (the ciphertexts of the `protected` items and of the proxy password). **Status:** done

## Task 6: feat(core): add the global variables to the job message
- **Criteria:** WRS-03 (a global variable), WRS-08 (a secret global variable, the global proxy). **Status:** done

## Task 7: feat(core): limit the job messages of the waiting runs
- **Criteria:** WRS-07 (the settings, the transport)
- **Read:** plan: Interfaces and contracts (the transport SPI, the settings), Risks, decision 3; architecture: 5.3, 6.4, decisions 4, 13, 20, 24, 73
- **Function:** A start above a size limit fails with the setting key and the limit. A broker connection in the settings gives `transport-not-available`, and core does not use its own engine.
- **Tests:** WaitingRunsTest (unit, `core.dispatch`); JobMessageLimitIntegrationTest, RunTransportIntegrationTest, RunLimitSettingsIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Set `runs.max-job-message-size-mb` to 1 and start a workflow with 2 MB of random text; expect `job-message-too-large`. 2. Set it to 15 and `runs.max-waiting-size-mb` to 10. 3. Start a workflow with 4 MB of random text 5 times; expect `too-many-waiting` for the last run. 4. Set `broker.host`; expect `transport-not-available`. 5. Remove it and restart core; expect `waiting`.
- **Size:** approximately 250 lines
- **Depends on:** task 4
- **Status:** open
