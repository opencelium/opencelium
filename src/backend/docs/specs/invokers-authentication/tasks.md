# Invoker authentication: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(invoker): accept authentication steps in the invoker check
- **Criteria:** IVA-01. **Status:** done

## Task 2: feat(invoker): examine the items and the step references
- **Criteria:** IVA-02, IVA-03. **Status:** done

## Task 3: feat(invoker): find reference cycles and incorrect authentication steps
- **Criteria:** IVA-04, IVA-05
- **Read:** plan: Interfaces and contracts, Risks, decision 3; architecture: decision 38
- **Function:** The check names each item of a reference cycle, and each authentication step that breaks a rule of IVA-05.
- **Tests:** ReferenceCycleRulesTest, AuthenticationStepRulesTest, TestOperationRulesTest (unit, core)
- **Hand test:** 1. Start core and log in as admin. 2. In the example file, change the header of `method-B` to `{token}`. 3. Add a step `method-C` that no item names. 4. Add a required header without a value to `method-A`. 5. Send each file to the check; expected: `reference-cycle`, `unused-step`, `missing-step-default`.
- **Size:** approximately 280 lines
- **Depends on:** task 2
- **Status:** in work
