# Workflow templates: the repair of an old template file: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Each task also changes the expected sample files of its parts.

## Task 1: feat(core): name each part of an old template file to repair
- **Criteria:** WLR-01, WLR-02, WLR-08. **Status:** done

## Task 2: feat(core): start no run before the repair of each part
- **Criteria:** WLR-06, WLR-07. The test of WLR-06.2 is in the feature workflows-run-log. **Status:** done

## Task 3: feat(core): give each part to repair its exact cause
- **Criteria:** WLR-03. **Status:** done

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
- **Status:** in work
