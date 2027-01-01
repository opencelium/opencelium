# Workflow templates: the legacy logic: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

After each task, a part that only a later task converts has a stop script. Thus no task gives a workflow that sends an incorrect value. Each task also changes the sample files and the expected files of its parts.

## Task 1: feat(core): convert the conditions of an old template file
- **Criteria:** WTG-01, WTG-02, WTG-03
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the place of a stop script, the old text, the endpoint), Test strategy, Risks, decision 3; architecture: 3.4, 6.8, decisions 6, 61, 68, 71
- **Function:** An IF of an old template file has its condition as an expression, and a run goes into the correct branch. A condition that a save refuses has a stop script with the old text. Until task 3, a condition on the element of a `forin` or `SplitString` LOOP has a stop script.
- **Tests:** `OldConditionTest`, `ConditionConversionTest`, `ConditionResultTest` with the recorded results of OpenCelium 5.3.1, `RefusedPartsTest`, `StopScriptTest`, `ConversionSizeTest`, `SampleTemplateFilesTest` (unit); `LegacyTemplateRunIntegrationTest`, `LegacyTemplateLogTest` (full application)
- **Hand test:**
  1. Upload each of your own old template files. Count the warnings `stop-script` with a path to `condition`.
  2. Compare 5 conditions with their old texts, 1 of them with `AllowList`.
  3. Make a workflow from a file with a condition and without a script.
  4. Start it 2 times, with data for each result of the condition.
  5. Only a condition without a rule has a stop script. Each run goes into the correct branch.
- **Size:** approximately 600 lines. The plan names 1 seam, the reader and the writer of a condition, and the reader alone has no use.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): convert the scripts of an old template file
- **Criteria:** WTG-06, WTG-07, WTG-08.1
- **Read:** plan: Interfaces and contracts, Test strategy (WTG-06 to WTG-08, the cloud mode), Risks (the busy computer), decisions 1, 2; architecture: 3.3, 3.4, 6.8, decisions 80, 81
- **Function:** A field binding with JavaScript code fills its field with the result of that code in a run. Code that a save refuses has a stop script, and the response has no warning for a converted script.
- **Tests:** `OldScriptConversionTest`, `OldScriptRunTest` with the real script engine, `FieldBindingConversionTest`, `StopScriptPlaceTest`, `RefusedPartsTest`, `SampleTemplateFilesTest` (unit); `LegacyTemplateUploadIntegrationTest`, `LegacyTemplateRunIntegrationTest`, `LegacyTemplateLogTest` (full application)
- **Hand test:**
  1. Upload each of your own old template files. Count the warnings `stop-script` with a path to `body`.
  2. Compare 3 converted scripts with their old code.
  3. Make a workflow from a file with a script, and start it.
  4. Upload a file with a syntax error in its code, and a file with a Python script.
  5. The external system gets the result of the old code. Step 4 gives 201 with the warning `stop-script`.
- **Size:** approximately 400 lines
- **Depends on:** task 1
- **Status:** open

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
- **Status:** open
