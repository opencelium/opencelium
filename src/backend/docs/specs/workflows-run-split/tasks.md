# Workflows: a list in more than 1 request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): send a list in more than 1 request
- **Criteria:** SPL-01, SPL-03, SPL-06 for a `list` without a place, SPL-09. **Status:** done

## Task 2: feat(execution): show the failed requests of a divided list
- **Criteria:** SPL-02, SPL-07, SPL-08 for `failed` without a request selector. **Status:** done

## Task 3: feat(execution): read each response of a divided list
- **Criteria:** SPL-08. **Status:** done

## Task 4: feat(execution): fill a list from the description of 1 element
- **Criteria:** SPL-04, SPL-05, SPL-06
- **Read:** plan: Approach, Interfaces and contracts (the source list, the path dialect, the start of a run, the values of the elements), Test strategy, Risks, decisions 4, 5, 6; engine document: 5, 6; architecture: 3.3, decisions 61, 64, 68, 69, 71, 80, 81
- **Function:** A node describes 1 element in `[ ]`, and each element of the source list gives 1 element. The PR corrects architecture section 3.3 (the path dialect, the reader of a reference, the execution data) and these specs: workflows-request, workflows-run-loop, execution-data and workflows-scripts-run.
- **Tests:** `ReferenceSourceListTest`, `PathValueReaderTest`, `ExecutionDataElementsTest`, `NodeElementTest`, `NodeElementErrorTest`, `NodeElementScriptTest`, `NodeSecretPlaceTest`, `NodeSplitStopTest`, `NodeSplitElementRulesTest` (unit); `RunSplitElementIntegrationTest`, `RunValueLogTest`, `WorkflowCheckIntegrationTest` (full application)
- **Hand test:**
  1. Describe a ticket in `[ ]` with `id` and `title`. The source has 3 tickets, and ticket 2 has no title.
  2. Start the workflow. Then add `?` to the title, and start it again.
  3. Describe an element with the `id` of a node in a LOOP. Round 2 of 3 fails with `onError` `continue`.
  4. Give `id` and `title` references to 2 different lists, and save.
  5. Run 1 names `element` 1, run 2 sends 3 tickets, and run 3 sends 2. The save gives `split-source-list`.
- **Size:** approximately 600 lines. Without the save, the values or the fill, a person cannot see the function.
- **Depends on:** task 3
- **Status:** in work
