# Workflow templates: the legacy logic: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

After each task, a part that only a later task converts has a stop script. Thus no task gives a workflow that sends an incorrect value. Each task also changes the sample files and the expected files of its parts.

## Task 1: feat(core): convert the conditions of an old template file
- **Criteria:** WTG-01, WTG-02, WTG-03. **Status:** done

## Task 2: feat(core): convert the scripts of an old template file
- **Criteria:** WTG-06, WTG-07, WTG-08.1. **Status:** done

## Task 3: feat(core): convert the other loops of an old template file
- **Criteria:** WTG-04, WTG-05, WTG-08
- **Read:** plan: Approach, Interfaces and contracts (the place of a stop script), Test strategy (WTG-04, WTG-05, the sample files), Risks (the element of another object), Definition of done; architecture: 3.4, 6.8, decisions 61, 68, 69
- **Function:** A LOOP with `forin` or `SplitString` goes through its fields or its parts. Each step in it reads its element. The new pair of sample files shows these LOOPs with webhook values.
- **Tests:** `LoopReferenceTest`, `WebhookReferenceTest`, `ConditionConversionTest`, `RefusedPartsTest`, `SampleTemplateFilesTest` (unit); `LegacyTemplateUseIntegrationTest`, `LegacyTemplateRunIntegrationTest` (full application)
- **Hand test:**
  1. Read the new sample file, and look for customer data, a host name or a credential.
  2. Upload it, make a workflow from it, and make a webhook for that workflow.
  3. Call the webhook with an object of 2 fields and the text `a;;b;;`.
  4. Upload the same file with the separator `'|'`.
  5. The object gives 2 rounds and the text 3 rounds. Step 4 gives a stop script in `items`.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** in work
