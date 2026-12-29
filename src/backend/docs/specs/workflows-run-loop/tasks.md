# Workflows: the LOOP node in a run: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): run a loop 1 round after the other
- **Criteria:** WLO-01, WLO-03, WLO-04, WLO-05, WLO-06, WLO-07, WLO-08. The tests of `round` in an error are in task 2, and the test of an open request in another round is in task 3.
- **Read:** plan: Interfaces and contracts, Test strategy, Risks, decisions 1, 2; engine document: 4, 6, 8, 10; architecture: 3.3, 3.4, decisions 69, 71, 72, 75
- **Function:** A run executes a LOOP with an expression as `items`, also in another LOOP, and the run record shows its rounds and its executions. A script as `items` still gives `script-not-supported`. The PR changes WRN-01 of the workflows-run spec, and the sentences on a LOOP in that spec and in the workflows-run-errors spec.
- **Tests:** `FlowLoopTest`, `RunLoopsTest`, `RunExecutionTest`, `RunPreparationTest`, `StartedRunTest` (unit); `RunLoopIntegrationTest`, `RunValueLogTest`, `CalculatedEndIntegrationTest`, `RunSizeIntegrationTest` (full application)
- **Hand test:**
  1. Start core, and a test server that gives a list with 3 tickets.
  2. Save a workflow with a LOOP over this list and 1 `POST` request in the LOOP.
  3. Start the workflow and read its run record during the run.
  4. Give an empty list and start the workflow again.
  5. The first run shows 3 rounds and 3 executions of the node, and the second run shows 0 rounds.
- **Size:** approximately 950 lines. Above 700 lines, the reviewer decides. The reason: a run record without the counts shows a wrong state for each node in a LOOP.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): name the round of an error in a loop
- **Criteria:** WLO-03, WLO-06, WLO-07, for `round` in an error
- **Read:** plan: Interfaces and contracts (the reports), Test strategy (the 2 groups of errors), decision 3; engine document: 9; architecture: decision 75
- **Function:** Each error in a LOOP shows the number of its round, also in a LOOP in a LOOP. The reason of a failed run comes before the errors of the rounds that continued, also when 1 node has the 2 kinds of errors.
- **Tests:** `FlowLoopTest`, `StopSignTest`, `OpenRunTest`, `RunLoopsTest`, `StartedRunTest` (unit); `EngineReportsIntegrationTest`, `RunLoopIntegrationTest` (full application)
- **Hand test:**
  1. Let the test server answer the second ticket with the status code 404.
  2. Set `continue` at the node in the LOOP, start the workflow and read its run record.
  3. Remove `continue`, start the workflow again and read its run record.
  4. The 2 runs show an error with `"round": [1]`. The first run is `completed`, and the second run is `failed`.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): open more than 1 round of a loop at a time
- **Criteria:** WLO-02, and WLO-06 for an open request in another round
- **Read:** plan: Approach, Test strategy (the orders), Risks; engine document: 8, 13; architecture: decision 72
- **Function:** `concurrency` of a LOOP gives the number of rounds that are open together. An error or a stop in 1 round starts no new round, and the LOOP waits for each open request.
- **Tests:** `FlowOpenRoundsTest`, `FlowLoopTest`, `OpenNodesTest`, `FlowPauseTest`, `RunLoopsTest`, `RunPreparationTest` (unit); `RunLoopIntegrationTest` (full application)
- **Hand test:**
  1. Let the test server give 6 tickets and wait 3 seconds before each answer to a `POST` request.
  2. Start the workflow without `concurrency`, and read the times of the run.
  3. Set `concurrency` 3 and start the workflow again.
  4. The first run needs approximately 18 seconds, and the second run needs approximately 6 seconds.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): use a script as the items of a loop
- **Criteria:** WLO-04 and WLO-05, for a script as `items`
- **Read:** plan: Modules and packages, Interfaces and contracts, Definition of done; architecture: 3.3, decisions 71, 80; workflows-scripts-run spec: the results of a script
- **Function:** A script gives the list of a LOOP. The code `script-not-supported` stays only for an installation without a script engine. The PR changes the sentences on a LOOP in the workflows-scripts-run spec.
- **Tests:** `LoopScriptActionTest`, `RunLoopScriptTest`, `RunScriptPreparationTest`, `OpenNodesTest` (unit); `RunLoopIntegrationTest`, `RunScriptIntegrationTest` (full application)
- **Hand test:**
  1. Save a LOOP with a script as `items` that returns only the open tickets.
  2. Start the workflow and read its run record.
  3. Change the script so that it returns a text, and start the workflow again.
  4. The first run shows 1 round for each open ticket. The second run fails with `wrong-result` at the LOOP.
- **Size:** approximately 300 lines
- **Depends on:** task 1
- **Status:** open
