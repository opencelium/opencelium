# Workflow templates: the legacy format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

After each task, a part that only a later task converts has a stop script. Thus no task gives a workflow that sends an incorrect value.

## Task 1: feat(core): convert the steps of an old template file
- **Criteria:** WTL-01, WTL-02 without WTL-02.3, WTL-03 for a step without an equal part, WTL-05. **Status:** done

## Task 2: feat(core): convert the requests of an old template file
- **Criteria:** WTL-02.3, WTL-03 for a part that a save refuses, WTL-04, WTL-06. **Status:** done

## Task 3: feat(core): convert the references of an old template file
- **Criteria:** WTL-07
- **Read:** plan: Test strategy (WTL-07, the size and the time), Risks, decision 5; architecture: 3.3, 3.4, decisions 61, 65, 68, 69
- **Function:** A value with an old reference reads the same value in the new workflow, also in a LOOP and from a webhook. A `for` LOOP goes through its list. Until task 4, the field of each field binding has a stop script.
- **Tests:** `OldReferenceTest`, `ReferenceConversionTest`, `LoopReferenceTest`, `WebhookReferenceTest`, `ConversionSizeTest`, `OldTemplateConversionTest` (unit); `LegacyTemplateRunIntegrationTest`, `LegacyTemplateLogTest` (full application)
- **Hand test:**
  1. Write an old template file with 2 methods. Method 1 reads a list, and method 2 is in a `for` LOOP.
  2. Put a reference to `id` of the list element into the URL of method 2.
  3. Upload the file, make a workflow from it, and start the workflow.
  4. Change the color in the reference to an unknown color, and upload the file with another name.
  5. The server gets 1 request for each `id`. The second upload has a stop script at the reference.
- **Size:** approximately 550 lines
- **Depends on:** task 2
- **Status:** in work

## Task 4: feat(core): convert the field bindings of an old template file
- **Criteria:** WTL-02.4, WTL-08, WTL-09
- **Read:** plan: Test strategy (WTL-08, WTL-09), Risks (the sample files), Definition of done, decision 4; architecture: 3.4, 6.8
- **Function:** A field binding that only copies a value fills its field in the new workflow. The refusal of a file with a missing body names the step, the cause and the repair. The repository has the sample files and their expected files. Until the workflows-templates-legacy-logic feature, each condition and each other script has a stop script.
- **Tests:** `FieldBindingConversionTest`, `OldTemplateConversionTest`, `SampleTemplateFilesTest` (unit); `WorkflowTemplateControllerTest` (slice); `LegacyTemplateLogTest`, `LegacyTemplateUseIntegrationTest`, `LegacyTemplateRunIntegrationTest` (full application)
- **Hand test:**
  1. Read each sample file, and look for customer data, a host name or a credential.
  2. Upload each of your own old template files of OpenCelium 5. A file with a missing body gets `incomplete-old-template`.
  3. Compare the nodes and the warnings of 3 of them with their old files.
  4. Make a workflow from a file without a condition and without a script, and start it.
  5. Each complete file with a method gives 201. The run completes, and the external system gets the correct values.
- **Size:** approximately 300 lines
- **Depends on:** task 3
- **Status:** open
