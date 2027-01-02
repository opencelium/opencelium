# Workflow templates: the repair of an old template file: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Each task also changes the expected sample files of its parts. Until task 3, a part whose cause the converter does not know has the cause `other`. The text of this cause is correct for each part.

## Task 1: feat(core): name each part of an old template file to repair
- **Criteria:** WLR-01, WLR-02, WLR-08
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Test strategy (WLR-01, WLR-02, WLR-08, the last line, 100 warnings), Risks (the large workflow, the rule without its own cause); architecture: 3.4, 6.8, decisions 19, 36, 43, 62, 70
- **Function:** Each read, save and check of a workflow and of its workflow template lists the open places with their cause and their repair text. A repaired place leaves the list.
- **Tests:** `OpenPlaceRulesTest`, `StopScriptTest`, `StopScriptPlaceTest`, `RefusedPartsTest`, `SampleTemplateFilesTest` (unit); `OpenPlaceIntegrationTest`, `LegacyTemplateUploadIntegrationTest`, `LegacyTemplateRunIntegrationTest`, `WorkflowTemplateUploadIntegrationTest`, `ApiDocsTest` (full application)
- **Hand test:**
  1. Upload each of your own old template files. Read each workflow template again, and compare the 2 lists of warnings.
  2. Make a workflow from a file with 2 open places or more.
  3. Repair 1 place with `PATCH`, and read the workflow.
  4. Download the template file of a workflow template with an open place, and upload it with another name.
  5. The lists are equal, without the removed parts. The repaired place is not in the list. Step 4 gives the warnings again.
- **Size:** approximately 400 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): start no run before the repair of each part
- **Criteria:** WLR-06, WLR-07. The test of WLR-06.2 is in the feature workflows-run-log.
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the open place, the error of a run), Test strategy (WLR-06, WLR-07), Definition of done; architecture: 3.4, 6.8, decisions 36, 73, 82; engine document: 2
- **Function:** A run of a workflow with an open place fails at its turn and sends no request. The run record names each open place with its cause and its repair text.
- **Tests:** `RunChecksTest`, `GlobalVariableReferencesTest` (unit); `RunOpenPlaceIntegrationTest`, `LegacyTemplateRunIntegrationTest`, `ApiDocsTest` (full application)
- **Hand test:**
  1. Make a workflow from an old file with 2 open places, 1 of them in a branch of an IF.
  2. Start it, and read the run record.
  3. Make a webhook for it, call the webhook, and read the run record.
  4. Repair the 2 places, and start the workflow again.
  5. The first 2 runs are `failed` and name the 2 places, without a request. The last run sends its requests.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): give each part to repair its exact cause
- **Criteria:** WLR-03
- **Read:** plan: Interfaces and contracts (the cause of a refused part), Test strategy (WLR-03, a hostile file), Risks (the rule without its own cause), decisions 1, 2; architecture: 3.4, 6.8, decisions 6, 61, 64
- **Function:** Each open place of a converted file has the cause of the spec, so its repair text tells the OpenCelium user what to enter. For example, a condition on an XML response tells how to read the response as a text.
- **Tests:** `StopScriptCauseTest`, `ReferenceConversionTest`, `ConditionConversionTest`, `LoopReferenceTest`, `FieldBindingConversionTest`, `OldScriptConversionTest`, `RefusedPartsTest`, `ConversionSizeTest`, `SampleTemplateFilesTest` (unit); `LegacyTemplateUploadIntegrationTest` (full application)
- **Hand test:**
  1. Upload each of your own old template files, and count the warnings of each cause.
  2. Compare 5 causes with the old file, 1 of them in a condition and 1 in a LOOP.
  3. Repair a place with the cause `xml-response` as its repair text says.
  4. Repair a place with the cause `xml-request` in the same way, and start the 2 workflows.
  5. Each cause agrees with the old file, and the 2 runs send the correct values.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): name the nodes and the missing fields in a stop script
- **Criteria:** WLR-04, WLR-05
- **Read:** plan: Test strategy (WLR-04, WLR-05, a hostile file, a hostile name), Risks (the comment lines, the targets, the early aliases), decisions 2, 3; architecture: 3.4, 6.5, 6.8, decisions 6, 61, 64
- **Function:** The comment of a stop script names the node of each old color, the reference of each variable of old code, and each missing field. It never shows the value of a field.
- **Tests:** `StopScriptCommentTest`, `StopScriptTest`, `FieldBindingConversionTest`, `RefusedPartsTest`, `ConversionSizeTest`, `SampleTemplateFilesTest` (unit); `LegacyTemplateLogTest`, `LegacyTemplateUploadIntegrationTest` (full application)
- **Hand test:**
  1. Upload an old file with a condition without a rule, and read the code of its stop script.
  2. Do the same with a Python script that has 2 variables.
  3. Upload a file with a typed value in the header `Authorization`.
  4. Look for this value in the 2 responses and in the application log.
  5. Each comment names the nodes, the variables and the missing header. The value is in no place.
- **Size:** approximately 300 lines
- **Depends on:** task 3
- **Status:** open
