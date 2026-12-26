# Workflows: the scripts: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

The engine executes no run with a script. Thus no script and no text of a script leaves OpenCelium, also before task 4.

## Task 1: feat(core): keep a script node in a workflow
- **Criteria:** WSC-01 (a script node), WSC-05, WSC-06, WSC-07 (a script node), WSC-08 (`{#` in the code), WSC-09. **Status:** done

## Task 2: feat(core): permit a script in a field, an if and a loop
- **Criteria:** WSC-01 (each place of `$oc_script`), WSC-04, WSC-07 (a header, a script as `url`), WSC-08 (a placeholder in an input). **Status:** done

## Task 3: feat(core): examine the code of a script at a save
- **Criteria:** WSC-01 (the cloud mode), WSC-02, WSC-03. **Status:** done

## Task 4: feat(execution): fail a run with a script before its first request
- **Criteria:** no criterion of its own: the first line of "Out of scope", and the code `script-not-supported` of the workflows-run-start spec
- **Read:** plan: Modules and packages, decision 4, Interfaces and contracts (the failed run); architecture: 3.3, 3.4, decisions 72, 73, 75, 80; execution-engine-arch: sections 2, 3
- **Function:** The run record of a workflow with a script shows `failed` and the reason. The feature that runs a script removes this refusal.
- **Tests:** RunPreparationTest, RunIntakeTest (unit, `execution.engine`); RunScriptIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Start a workflow with a script node and read its run record; expect `failed` with `script-not-supported`. 2. Do the same with a script as the condition of an IF; expect the same code. 3. Start a workflow with 1 `request` node and without a script; expect `completed`.
- **Size:** approximately 150 lines
- **Depends on:** task 2
- **Status:** in work
