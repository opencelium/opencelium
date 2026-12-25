# Workflows: the scripts: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Until task 3 is done, core keeps a script without an examination of its code. The engine executes no run with a script. Thus no script and no text of a script leaves OpenCelium, also before task 4.

## Task 1: feat(core): keep a script node in a workflow
- **Criteria:** WSC-01 (a script node), WSC-05, WSC-06, WSC-07 (a script node), WSC-08 (`{#` in the code), WSC-09. **Status:** done

## Task 2: feat(core): permit a script in a field, an if and a loop
- **Criteria:** WSC-01 (each place of `$oc_script`), WSC-04, WSC-07 (a header, a script as `url`), WSC-08 (a placeholder in an input). **Status:** done

## Task 3: feat(core): examine the code of a script at a save
- **Criteria:** WSC-01 (the cloud mode), WSC-02, WSC-03
- **Read:** plan: Approach, Modules and packages, decisions 1, 2, 3, Interfaces and contracts (the script engine, the errors, the build rules, the dependency), Test strategy, Risks; architecture: 3.3, 3.4, 5.2, 6.9, decisions 72, 80, 81; execution-engine-arch: sections 12, 13
- **Function:** A save and the check endpoint show a syntax error of a script with its line. A script above a limit gets an error, and the cloud mode refuses a new script.
- **Tests:** QuickJsCheckTest, QuickJsLimitsTest, InputNameTest (unit, `execution.script`); ScriptCodeRulesTest (unit, `core.workflow.rules`); ScriptCheckIntegrationTest, ScriptBusyIntegrationTest, ScriptCloudTest, ScriptLogTest (full application, `core.workflow.store`); BuildRulesTest (`core`, `execution`, `worker`); WorkerApplicationTest (`worker`)
- **Hand test:** 1. Save a script with `const y = ;` in line 2; expect `script-syntax` with line 2. 2. Save the code `}`, `x();`, `function b() {` in 3 lines; expect `script-syntax`. 3. Save `while (true) {}`; expect a normal save. 4. Save 1 `let` with 49,000 characters of names; expect `script-outside-limits` after approximately 1 second. 5. Start core in the cloud mode and save a script; expect `script-service-missing`.
- **Size:** approximately 500 lines, above the target: a sandbox without its limits must not go to `next`.
- **Depends on:** tasks 1, 2
- **Status:** open

## Task 4: feat(execution): fail a run with a script before its first request
- **Criteria:** no criterion of its own: the first line of "Out of scope", and the code `script-not-supported` of the workflows-run-start spec
- **Read:** plan: Modules and packages, decision 4, Interfaces and contracts (the failed run); architecture: 3.3, 3.4, decisions 72, 73, 75, 80; execution-engine-arch: sections 2, 3
- **Function:** The run record of a workflow with a script shows `failed` and the reason. The feature that runs a script removes this refusal.
- **Tests:** RunPreparationTest, RunIntakeTest (unit, `execution.engine`); RunScriptIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Start a workflow with a script node and read its run record; expect `failed` with `script-not-supported`. 2. Do the same with a script as the condition of an IF; expect the same code. 3. Start a workflow with 1 `request` node and without a script; expect `completed`.
- **Size:** approximately 150 lines
- **Depends on:** task 2
- **Status:** open
