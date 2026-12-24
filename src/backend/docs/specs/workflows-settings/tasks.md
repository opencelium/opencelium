# Workflows settings: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

No setting has an effect on a run in this feature, because core cannot start a run. The hand tests use the endpoints of the workflows and the settings API.

## Task 1: feat(core): keep the settings of a workflow
- **Criteria:** WFS-01, WFS-02, WFS-06. **Status:** done

## Task 2: feat(core): show the applied settings of a workflow
- **Criteria:** WFS-07, WFS-08, WFS-09
- **Read:** plan: Modules and packages, Interfaces and contracts (the applied settings, the admin settings, the 2 new reads of a setting), Risks, decision 1; architecture: 3.4, 6.4, decisions 20, 24, 36, 51; the settings-and-secrets spec
- **Function:** An admin sets the time zone of the tenant and the admin limits through the settings API. A read of a workflow shows the settings that its next run uses. The PR also adds the field to the workflows spec.
- **Tests:** AppliedSettingsTest (unit, `workflow.settings`); SettingsServiceReadTest (unit, `settings`); WorkflowAdminSettingsIntegrationTest (full application, `workflow.settings`); AppliedSettingsIntegrationTest (full application, `workflow.store`)
- **Hand test:** 1. Read the settings of a new installation; expect the 4 defaults. 2. Read a workflow without a choice; expect the time zone of the host. 3. Set `workflows.time-zone` to `Asia/Tashkent`; expect it in the next read. 4. Set `runs.max-duration-hours` to 1; expect 3600 seconds in the next read. 5. Send the read form as a `PUT`; expect no new choice.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** in work

## Task 3: feat(core): refuse a workflow setting above an admin limit
- **Criteria:** WFS-03, WFS-04, WFS-05
- **Read:** plan: Interfaces and contracts (the rules of the fields), Risks; architecture: 3.4, decisions 19, 62; the workflows spec (the errors and the warnings)
- **Function:** Core refuses a new choice above an admin limit, and the message gives the limit. After an admin lowers a limit, a stored choice gives a warning.
- **Tests:** AdminLimitRulesTest (unit, `workflow.rules`); AdminLimitIntegrationTest (full application, `workflow.store`); WorkflowCheckIntegrationTest (full application, `workflow.check`)
- **Hand test:** 1. Save a longest run time of 25 hours in seconds; expect 400 and the limit in the message. 2. Save 7200 seconds, then set the limit to 1 hour; expect a warning in the read. 3. Change only the workflow name; expect 200 and the warning. 4. Forbid the full log, then turn it on in the workflow; expect 400.
- **Size:** approximately 150 lines
- **Depends on:** task 2
- **Status:** open
