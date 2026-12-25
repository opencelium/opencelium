# Workflows: the scripts: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Until task 3 is done, core keeps a script without an examination of its code. No engine executes a run before the feature of the flow. Thus no script and no text of a script leaves OpenCelium, also before task 4.

## Task 1: feat(core): keep a script node in a workflow
- **Criteria:** WSC-01 (a script node), WSC-05, WSC-06, WSC-07 (a script node), WSC-08 (`{#` in the code), WSC-09
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the errors, the order of the rules), Risks; architecture: 3.2, 3.3, 6.1, decisions 61, 64, 68, 69, 70; execution-engine-arch: section 12; the workflows spec
- **Function:** An OpenCelium user saves and reads a workflow with a script node. A later node can hold a reference to the result of that node, and a wrong reader gets an error.
- **Tests:** ScriptNodeRulesTest, ReferenceRulesTest, OrderRulesTest, SecretPlaceRulesTest (unit, `core.workflow.rules`); InputNameTest (unit, `execution.script`); WorkflowReferenceTest, ReaderRuleTest (unit, `execution.reference`); NodePreparationTest (unit, `execution.node`); WorkflowScriptIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Save the example of the spec with `script_1`; expect the status code 201. 2. Move the script node after its reader; expect `reference-not-before`. 3. Name an input `class`; expect `invalid-input-name`. 4. Put `{#x}` into the code; expect a warning at the save and at the read. 5. Read `{#script_1.rs.body}` in a later node; expect `invalid-reference`.
- **Size:** approximately 450 lines, above the target: the node type, its reference and its rules need each other for a save.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): permit a script in a field, an if and a loop
- **Criteria:** WSC-01 (each place of `$oc_script`), WSC-04, WSC-07 (a header, a script as `url`), WSC-08 (a placeholder in an input)
- **Read:** plan: Interfaces and contracts (the errors, the order of the rules), Risks; architecture: 6.1, decisions 61, 62, 64, 68; the workflows spec, the global-variables spec
- **Function:** An OpenCelium user saves a workflow with a script as the value of a field, as the full URL, as a condition and as the list of a LOOP. A script at a place that is not permitted gets an error.
- **Tests:** ScriptPlaceRulesTest, NodeRulesTest, RequestRulesTest, ExpressionRulesTest, SecretPlaceRulesTest (unit, `core.workflow.rules`); WorkflowScriptIntegrationTest (full application, `core.workflow.store`); WorkflowPatchIntegrationTest (full application, `core.workflow.edit`)
- **Hand test:** 1. Save the 2 examples of the spec with a script as `url` and as `condition`; expect no error. 2. Put a script into the header `Authorization`; expect `script-not-permitted`. 3. Add a path parameter to the node with the script as `url`; expect `url-parameter-mismatch`. 4. Put `{token}` into a text of an input; expect a warning. 5. Put a secret global variable into a header of a `request` node with a script as `url`; expect `secret-address-refused`.
- **Size:** approximately 300 lines
- **Depends on:** task 1
- **Status:** open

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
- **Hand test:** 1. Start a workflow with a script node and read its run record; expect `failed` with `script-not-supported`. 2. Do the same with a script as the condition of an IF; expect the same code. 3. Start a workflow without a script; expect `waiting`.
- **Size:** approximately 150 lines
- **Depends on:** task 2
- **Status:** open
