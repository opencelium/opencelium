# Workflow templates: the legacy format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

After each task, a part that only a later task converts has a stop script. Thus no task gives a workflow that sends an incorrect value.

## Task 1: feat(core): convert the steps of an old template file
- **Criteria:** WTL-01, WTL-02 without WTL-02.3, WTL-03 for a step without an equal part, WTL-05
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Test strategy (WTL-01, WTL-02, WTL-03, WTL-05, the code of a stop script, an incorrect form), Risks, Definition of done, decision 1; architecture: 3.4, 6.9, decisions 19, 23, 36, 43, 44, 62
- **Function:** The upload takes an old template file and gives a workflow template with its steps, their order and the connector places. Until task 2, a stop script stands before each `operation` and `request` node, and the node has no request values. The PR corrects architecture section 3.4.
- **Tests:** `OldOperationNamesTest`, `OldStepsTest`, `OldTemplateConversionTest`, `StopScriptTest`, `FeatureBoundariesTest` (unit); `WorkflowTemplateControllerTest` (slice); `LegacyTemplateUploadIntegrationTest`, `LegacyTemplateRunIntegrationTest`, `LegacyTemplateLogTest` (full application)
- **Hand test:**
  1. Upload an old template file of OpenCelium 5 that has an IF and a LOOP.
  2. Read the new workflow template, and compare its steps with the old file.
  3. Make a workflow from it, and start the workflow.
  4. Upload the old file again with another name and with 1 index 2 times.
  5. Step 1 gives 201 and warnings. The run stops at the first stop script. Step 4 gives `invalid-old-template` with the index.
- **Size:** approximately 700 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): convert the requests of an old template file
- **Criteria:** WTL-02.3, WTL-03 for a part that a save refuses, WTL-04, WTL-06
- **Read:** plan: Modules and packages, Interfaces and contracts (the old names, the conversion warnings, the errors of a converted file), Test strategy (WTL-02, WTL-03, WTL-04, WTL-06, an incorrect form), Risks, decisions 2, 3; architecture: 3.4, 6.5, decisions 62, 64, 80, 81
- **Function:** Each node has the header, the query and the body of the old request. A typed credential and each other part that a save refuses becomes a stop script. Until task 3, a value with a reference has a stop script, and until task 4 also the field of each field binding.
- **Tests:** `OldQueryTest`, `RequestConversionTest`, `RefusedPartsTest`, `StopScriptPlaceTest`, `OldTemplateConversionTest` (unit); `LegacyTemplateUploadIntegrationTest`, `LegacyTemplateRunIntegrationTest`, `LegacyTemplateLogTest` (full application)
- **Hand test:**
  1. Write a typed password into the header `Authorization` of a method in an old template file.
  2. Upload the file, and download the new template file.
  3. Look for the password in the response and in the download.
  4. Upload an old file with `@{offset}` in a query, and read its warnings.
  5. The password is in no part. A stop script stands before the node. Step 4 shows `part-removed`.
- **Size:** approximately 650 lines. Without the repair of the refused parts, 1 typed credential refuses the full file.
- **Depends on:** task 1
- **Status:** open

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
- **Status:** open

## Task 4: feat(core): convert the field bindings of an old template file
- **Criteria:** WTL-08, WTL-09
- **Read:** plan: Test strategy (WTL-08, WTL-09), Risks (the sample files), Definition of done, decision 4; architecture: 3.4, 6.8
- **Function:** A field binding that only copies a value fills its field in the new workflow. The repository has the sample files and their expected files. Until the workflows-templates-legacy-logic feature, each condition and each other script has a stop script.
- **Tests:** `FieldBindingConversionTest`, `SampleTemplateFilesTest` (unit); `LegacyTemplateUseIntegrationTest`, `LegacyTemplateRunIntegrationTest` (full application)
- **Hand test:**
  1. Read each sample file, and look for customer data, a host name or a credential.
  2. Upload each of your own old template files of OpenCelium 5.
  3. Compare the nodes and the warnings of 3 of them with their old files.
  4. Make a workflow from a file without a condition and without a script, and start it.
  5. Each file with a method gives 201. The run completes, and the external system gets the correct values.
- **Size:** approximately 250 lines
- **Depends on:** task 3
- **Status:** open
