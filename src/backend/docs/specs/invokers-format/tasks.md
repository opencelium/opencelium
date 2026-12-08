# Invoker format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): refuse an unsafe or broken invoker file at the check
- **Criteria:** IVF-09, IVF-02. **Status:** done

## Task 2: feat(core): examine the invoker structure and give its json form
- **Criteria:** IVF-03, IVF-01, IVF-02. **Status:** done

## Task 3: feat(core): examine the ids, items, placeholders and urls of an invoker
- **Criteria:** IVF-04. **Status:** done

## Task 4: feat(core): examine the parameters and headers of an invoker
- **Criteria:** IVF-10. **Status:** done

## Task 5: feat(core): examine the bodies and fields and give each body a sample
- **Criteria:** IVF-06, IVF-01. **Status:** done

## Task 6: feat(core): examine the responses, error conditions and paths
- **Criteria:** IVF-07. **Status:** done

## Task 7: feat(core): examine the test operation and record the invoker format
- **Criteria:** IVF-08
- **Read:** plan: Interfaces and contracts, Test strategy, Definition of done, decision 6; architecture: 3.2, 3.3, 3.4, section 7, open decisions
- **Function:** The check names an incorrect test operation with its line number and its element path. The architecture document gets record 37 of the plan, the rows of sections 3.2, 3.3 and 3.4 and the open-list entry for the placeholder and OCEL.
- **Tests:** TestOperationRulesTest (unit)
- **Hand test:** 1. Set `test` to an unknown operation ID: 1 error. 2. Give the test operation a required parameter without a default value: 1 error. 3. Send the example file of the spec: `valid`.
- **Size:** approximately 100 lines and the architecture document
- **Depends on:** tasks 4, 5 and 6
- **Status:** in work
