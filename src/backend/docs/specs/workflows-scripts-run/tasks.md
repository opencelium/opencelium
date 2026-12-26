# Workflows: the run of a script: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

A run with a script that needs an open task fails with `script-not-supported` before its first request.

Before task 1, a refactoring PR moves the script engine with QuickJS into its own package. It also makes build rule 11 narrower (plan: Modules and packages, Definition of done).

## Task 1: feat(execution): fail a run with a mistake in a script
- **Criteria:** WSR-09
- **Read:** plan: Modules and packages, decision 2, Interfaces and contracts (the script engine, no script engine, the job message, the settings, the run record), Risks; architecture: 3.3, 6.4, decisions 24, 64, 76, 78, 80, 81
- **Function:** The preparation of a run examines the code and the inputs of each script with the limits of the 2 new settings. The run record shows each mistake, with its line. The PR changes the table of mistakes in the workflows-run spec.
- **Tests:** RunScriptPreparationTest (unit, `execution.engine`); QuickJsMemoryTest (unit, `execution.script.quickjs`); JobMessageFormTest (unit, `common.transport`); RunLimitSettingsIntegrationTest, RunScriptIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Save a script node with a global variable as its input. 2. Make the global variable secret and start the workflow. 3. Read the run; expect `failed` with `secret-place` at the input. 4. Set `runs.max-script-seconds` to 61; expect 400. 5. Read `/api/settings`; expect 5 seconds and 128 MB.
- **Size:** approximately 450 lines. The plan names no seam.
- **Depends on:** the refactoring PR
- **Status:** in work

## Task 2: feat(execution): run a script node
- **Criteria:** WSR-01, WSR-03, WSR-04, WSR-08
- **Read:** plan: Approach, Modules and packages, decisions 2, 4, Interfaces and contracts, Test strategy, Risks; architecture: 3.3, 6.8, decisions 3, 69, 72, 75, 80, 81; execution-engine-arch: sections 6, 12, 13
- **Function:** A run executes each script node, and the later nodes read its result. Until task 3, each error of a script gives `script-failed` without its cause. The PR changes "The flow" and "Out of scope" in the workflows-run spec.
- **Tests:** ScriptRunnerTest (unit, `execution.script`); QuickJsRunTest, QuickJsSandboxTest (unit, `execution.script.quickjs`); ScriptNodeTest (unit, `execution.node`); ExecutionDataScriptTest (unit, `execution.data`); RunScriptIntegrationTest, RunScriptLogTest (full application, `core.dispatch`)
- **Hand test:** 1. Run a script node that counts a list, and a request with the result; expect the number at the server. 2. Read the run; expect `done` for each node. 3. Return the ID 9007199254740993; expect a text with each digit. 4. Print an input with `console.log`; search the application log for it; expect nothing.
- **Size:** approximately 850 lines: above 700 lines, the reviewer decides. The sandbox has no visible effect without its first user.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): show the cause of a failed script
- **Criteria:** WSR-06, WSR-07
- **Read:** plan: Interfaces and contracts (the script engine, the script runner, the sandbox, the run record), Test strategy, Risks; architecture: decisions 43, 75, 80, 81
- **Function:** The run record shows why a script failed: the error name with the line, a wrong result, or the limit with its setting key.
- **Tests:** QuickJsFailureTest, QuickJsRunLimitsTest (unit, `execution.script.quickjs`); ScriptNodeErrorTest (unit, `execution.node`); RunScriptErrorIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Run `null.x;` in line 3 of a script node; expect `script-failed`, `TypeError` and the line 3. 2. Remove `return`; expect `wrong-result`. 3. Run `while (true) {}`; expect `above-limit` with the setting key after 5 seconds. 4. Run another workflow during step 3; expect `completed`.
- **Size:** approximately 350 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): give a script the time zone of its workflow
- **Criteria:** WSR-05
- **Read:** plan: decision 1, Interfaces and contracts (the sandbox), Test strategy, Risks; architecture: decision 80; workflows-settings spec: the settings
- **Function:** `Date` in a script uses the time zone in the applied settings of the workflow. Until this task, it uses UTC.
- **Tests:** QuickJsDateTest (unit, `execution.script.quickjs`); RunScriptDateIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Set the time zone `Europe/Berlin` in a workflow. 2. Return `new Date('2030-01-15T07:00:00Z').getHours()`; expect 8. 3. Use July; expect 9. 4. Return `new Date('2030-01-15T08:00').toISOString()`; expect 07:00.
- **Size:** approximately 300 lines
- **Depends on:** task 2
- **Status:** open

## Task 5: feat(execution): use a script as a value of a request
- **Criteria:** WSR-02 (a body, a parameter, a header, `url`), WSR-06 (no request after an error)
- **Read:** plan: Modules and packages, Interfaces and contracts (the script runner), Test strategy; architecture: 3.3, decisions 50, 62, 64, 69, 76
- **Function:** A script gives a value of a request, or its full URL. The external system gets the result, and a later node can read it from the request.
- **Tests:** NodeFillScriptTest, NodeUrlScriptTest, NodePagingScriptTest (unit, `execution.node`); RunRequestScriptIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Put a script that returns a number into a body; expect a JSON number at the server. 2. Use a script as `url` with an accepted address; expect the request. 3. Return another address; expect `new-address` and no request. 4. Let the script fail; expect `failed` and no request.
- **Size:** approximately 500 lines. The plan names no seam.
- **Depends on:** task 3
- **Status:** open

## Task 6: feat(execution): use a script as the condition of an if node
- **Criteria:** WSR-02 (`condition`)
- **Read:** plan: Modules and packages, Interfaces and contracts (the script runner); architecture: 3.3, decisions 71, 72, 80; execution-engine-arch: section 7
- **Function:** The result of a script selects the branch of an IF node. A run executes a script at each permitted place, except in a LOOP node.
- **Tests:** RunConditionScriptTest (unit, `execution.engine`); RunConditionScriptIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Return `false` from the condition of an IF; expect the branch `else` in the run record. 2. Return the text `yes`; expect `wrong-result` at the condition. 3. Read the run of step 2; expect `not-started` in the 2 branches.
- **Size:** approximately 200 lines
- **Depends on:** task 3, and task 4 of workflows-run
- **Status:** open

## Task 7: feat(execution): stop a run with a script
- **Criteria:** WRN-06 of workflows-run (a run with a script). The stop procedure of spec.md gives the rules.
- **Read:** plan: Interfaces and contracts (the stop, the workflows-run spec), Test strategy (the stop procedure); architecture: 3.3, decisions 72, 81; execution-engine-arch: section 4
- **Function:** After a stop, a script that waits does not start, and an open script ends without a request after it. The PR changes the stop procedure and the node state `stopped` in the workflows-run spec.
- **Tests:** RunScriptStopTest (unit, `execution.engine`); QuickJsStopTest (unit, `execution.script.quickjs`); RunScriptStopIntegrationTest (full application, `core.trigger`)
- **Hand test:** 1. Run a script node of 4 seconds with a request after it, and stop the run. 2. Read the run; expect `stopped`, `done` for the script node and `not-started` for the request. 3. Put the same script into a body and stop the run; expect `stopped` for the node and no request.
- **Size:** approximately 200 lines
- **Depends on:** task 5, and task 5 of workflows-run
- **Status:** open

## Task 8: build(execution): deliver the license texts of the script engine
- **Criteria:** no criterion of spec.md: decisions 3 and 4 of the plan
- **Read:** plan: decisions 3, 4, Definition of done; architecture: 6.9, decision 80
- **Function:** The 2 jars hold 1 text file with each named part of the script engine, its version, its license text and its copyright lines. The Gradle file names the version of QuickJS-NG.
- **Tests:** ScriptLicenseTest (unit, `execution.script.quickjs`)
- **Hand test:** 1. Build `oc-app.jar` and open the jar of `execution` in it. 2. Read the license file; expect 5 parts with their versions. 3. Compare the versions with the Gradle file; expect the same versions.
- **Size:** approximately 20 lines, and the license texts
- **Depends on:** the refactoring PR
- **Status:** open
