# Execution data: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Task 1 can start at each time. Task 6 can start after task 2, at the same time as tasks 3 to 5.

The feature has no endpoint for a value, so 2 test classes help with the hand tests. The example test holds a small workflow with its results, and it prints the answer of each question. The load test prints the time of questions to a large body. The command `./gradlew :execution:test --tests "<class>" --info` shows what they print.

## Task 1: feat(core): set the limits of the execution data
- **Criteria:** EXD-07 (the settings)
- **Read:** plan: Modules and packages, Interfaces and contracts (the settings), decision 5; architecture: 3.4, 6.4, decisions 13, 20, 24, 36, 69
- **Function:** An installation admin reads and changes the 3 limits through the settings API. A change has no effect until core can start a run. The task makes the package `core.dispatch`.
- **Tests:** RunLimitSettingsIntegrationTest (full application, `core.dispatch`); SettingsEndpointTest (full application, `core.settings`)
- **Hand test:** 1. Log in as an admin and read `GET /api/settings`; expect the group `runs` with 20, 5 and 1000. 2. Change `max-response-size-mb` to 50; expect 200. 3. Restart core and read again; expect 50. 4. Change it to 101; expect 400. 5. Change it to `null`; expect 20.
- **Size:** approximately 80 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): give the values of a response
- **Criteria:** EXD-01, EXD-06 (nodes outside a LOOP), EXD-07 (the limits of 1 evaluation)
- **Read:** plan: Modules and packages, Interfaces and contracts, Risks, decision 1; architecture: 3.3, decisions 3, 37, 61, 68, 69
- **Function:** A reference to the status code, a header or the body of a response gives its value, a reason or an error. The task makes the contract, the execution data and the view of a reader. Task 6 adds the limit for all evaluations together.
- **Tests:** PathValueTest, EvaluationGuardTest (unit, `execution.path`); ExecutionDataResponseTest, ExecutionDataLimitsTest, ExecutionDataExampleTest (unit, `execution.data`)
- **Hand test:** 1. Run the example test; expect `4711` for `{#createCI_1.rs.body.$.id}`. 2. Add the question `{#createCI_1.rs.body.$..name}`; expect a list. 3. Ask for `$.unknown`; expect `no-place`. 4. Ask for the node `skipped_1`; expect `not-executed`. 5. Set the size limit to 1 and ask for `large_1`; expect `above-limit`.
- **Size:** approximately 480 lines. It is above the target, because the contract, its first implementation and the evaluation of a path must be in 1 PR.
- **Depends on:** task 1 of workflows-expressions
- **Status:** open

## Task 3: feat(execution): give the values of the rounds of a loop
- **Criteria:** EXD-04, EXD-05, EXD-06 (`no-round`)
- **Read:** plan: Interfaces and contracts (the writes, the view), Test strategy; architecture: 3.3, decisions 8, 61, 69
- **Function:** A node in a LOOP gets the element, the number and the results of its own round. A node after the LOOP gets the value of 1 round or of each round.
- **Tests:** ExecutionDataRoundTest, RoundSelectorTest, ParallelRoundsTest, ExecutionDataExampleTest (unit, `execution.data`)
- **Hand test:** 1. Run the example test; expect the element of round 1 for `{#loop_1.item.$.id}`. 2. Add `{#createCI_2[*].rs.body.$.id}`; expect 3 values, with `null` for the skipped round. 3. Use `[-1]`; expect the last value. 4. Use `[7]`; expect `no-round`. 5. Use `[*][*]` for the inner LOOP; expect a list of lists.
- **Size:** approximately 280 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): give the values of requests, start data and items
- **Criteria:** EXD-02, EXD-03, EXD-06 (`no-part`, `no-variable`, `no-item`), EXD-08
- **Read:** plan: Interfaces and contracts (the start, the writes); architecture: 3.3, decisions 50, 62, 63, 68, 69
- **Function:** A reference gives a part of a request, a value of the start data or a global variable. A placeholder in an expression gives a public item of the connector of its own node.
- **Tests:** ExecutionDataRequestTest, ExecutionDataStartTest, ExecutionDataItemTest, ExecutionDataExampleTest (unit, `execution.data`)
- **Hand test:** 1. Run the example test; expect the title for `{#createCI_1.rq.body.$.Title}`. 2. Ask for `{#webhook.body.$.id}` and `{#global.limit}`; expect their values. 3. Ask for `{url}` in `createCI_1`; expect the URL. 4. Ask for `{url}` in `raw_1`; expect `no-item`. 5. Ask for `{password}` in `createCI_1`; expect `no-item`.
- **Size:** approximately 250 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(execution): protect the secret values of a run
- **Criteria:** EXD-09
- **Read:** plan: Interfaces and contracts (the start, the writes), Risks, decision 4; architecture: 6.5, decisions 13, 64, 68, 69
- **Function:** The value of a secret global variable has the secret mark, and the execution data keeps no plaintext of it. A read of the part of a request that got such a value gives an error.
- **Tests:** ExecutionDataSecretTest, ExecutionDataLogTest, ExecutionDataExampleTest (unit, `execution.data`)
- **Hand test:** 1. Run the example test; expect `secret` and no value for `{#global.token}`. 2. Ask for `{#raw_1.rq.header.$.Authorization}`; expect `secret-in-request`. 3. Ask for `{#raw_1.rq.header.$.Accept}`; expect the same error. 4. Ask for `{#raw_1.rq.body.$.id}`; expect its value. 5. Search the output for the plaintext; expect nothing.
- **Size:** approximately 180 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(execution): share the memory between the path evaluations
- **Criteria:** EXD-07 (all evaluations at the same time)
- **Read:** plan: Interfaces and contracts (the evaluation of a path), Risks, decision 3; architecture: 3.3, decisions 49, 69; the connectors-test spec
- **Function:** All evaluations of the application stay in 1 memory budget, also the evaluations of a connector test. A small evaluation does not wait for a large one. The task changes the connectors-test spec.
- **Tests:** MemoryBudgetTest, EvaluationThreadsTest, PathValueTest (unit, `execution.path`); ExecutionDataLoadTest (unit, `execution.data`)
- **Hand test:** 1. Run the load test; expect that the small questions end before the large one. 2. Set the memory limit in the test above half of the memory; expect `above-limit` for the large question. 3. Start core and test a connector; expect `ok`. 4. Test a connector whose error condition applies; expect `error-condition`.
- **Size:** approximately 380 lines
- **Depends on:** task 2
- **Status:** open

## Task 7: feat(execution): read a large body many times without a new parse
- **Criteria:** EXD-01 (a large body in a LOOP); its test for the values is in task 2
- **Read:** plan: Risks, decision 2; architecture: decisions 12, 69
- **Function:** Many questions to 1 large body need 1 parse, while the memory budget has space. The end of the run frees that memory.
- **Tests:** KeptBodiesTest (unit, `execution.path`); ExecutionDataLoadTest, ExecutionDataEndTest (unit, `execution.data`)
- **Hand test:** 1. Run the load test; expect 1,000 questions to a body of 20 MB in less than 10 seconds. 2. Give the test 2 bodies and a small budget; expect correct answers and a longer time. 3. Read the line for the end of the run; expect 0 bytes in the budget.
- **Size:** approximately 200 lines
- **Depends on:** tasks 3, 6
- **Status:** open
