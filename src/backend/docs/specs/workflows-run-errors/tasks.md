# Workflows: a run that continues after a failed request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): continue a run after a failed request
- **Criteria:** WRE-01, WRE-02, WRE-03
- **Read:** architecture: 3.3, 3.4, decisions 61, 62, 69, 72, 73, 76, 78; execution-engine-arch: sections 4, 5, 6, 9
- **Function:** A node can let its run continue after a failed request, and a later node can read if it failed. The PR changes the specs workflows, execution-data, workflows-request and workflows-run.
- **Tests:** FlowOnErrorTest (unit, `execution.engine.flow`); FailedReferenceTest (unit, `execution.reference`); ExecutionDataFailedTest (unit, `execution.data`); NodeOnErrorRulesTest (unit, `core.workflow.rules`); RunOnErrorIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Run a node with `continue` that gets 404, and then a second node; expect `completed` and 1 error. 2. Stop the server of the first node; expect the same state with another error code. 3. Add an IF node with `{#createCI_1.failed}`; expect the branch `then`. 4. Remove `onError`; expect `failed` and `not-started` for the second node. 5. Save a script node with `onError`; expect an error.
- **Size:** approximately 400 lines
- **Depends on:** nothing
- **Status:** in work
