# Invoker authentication: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(invoker): accept authentication steps in the invoker check
- **Criteria:** IVA-01
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, decisions 1, 5; architecture: 3.2, 3.4, decisions 37, 38
- **Function:** The check accepts the example file of the spec. Its JSON form shows each authentication step and the text of each private item, and each rule of an operation applies to a step.
- **Tests:** InvokerFormatFilesTest (unit, common), InvokerStructureTest, ElementPathsTest, InvokerJsonFormTest, AuthenticationStepCheckTest (unit, core), InvokerCheckEndpointTest (slice)
- **Hand test:** 1. Start core and log in as admin. 2. Send the example file of the spec to `POST /api/invokers/check`. 3. Remove the name of `getUsers`, then send the file again. 4. Expected: step 2 is valid, with the steps and the private texts in its JSON form. 5. Expected: step 3 gives `missing-attribute`.
- **Size:** approximately 300 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(invoker): examine the items and the step references
- **Criteria:** IVA-02, IVA-03
- **Read:** plan: Interfaces and contracts, decisions 2, 5; architecture: 3.3, decisions 37, 38
- **Function:** The check names each incorrect item and each incorrect step reference with its error code.
- **Tests:** PlaceholderTextExamineTest (unit, common), StepReferenceTest (unit, execution), ItemKindRulesTest, StepReferenceRulesTest (unit, core)
- **Hand test:** 1. Start core and log in as admin. 2. In the example file, give the item `url` the text `{username}`. 3. Add `encode="base64"` to the item `token`. 4. Change the text of `token` to `Bearer {#method-B.header.$.Authorization}`. 5. Send each file to the check; expected: `item-reference-not-allowed`, `encode-not-allowed`, `extra-step-item-text`.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(invoker): find reference cycles and incorrect authentication steps
- **Criteria:** IVA-04, IVA-05
- **Read:** plan: Interfaces and contracts, Risks, decision 3; architecture: decision 38
- **Function:** The check names each item of a reference cycle, and each authentication step that breaks a rule of IVA-05.
- **Tests:** ReferenceCycleRulesTest, AuthenticationStepRulesTest, TestOperationRulesTest (unit, core)
- **Hand test:** 1. Start core and log in as admin. 2. In the example file, change the header of `method-B` to `{token}`. 3. Add a step `method-C` that no item names. 4. Add a required header without a value to `method-A`. 5. Send each file to the check; expected: `reference-cycle`, `unused-step`, `missing-step-default`.
- **Size:** approximately 280 lines
- **Depends on:** task 2
- **Status:** open
