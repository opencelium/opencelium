# Workflows settings

## User story
As an OpenCelium user, I want each workflow to have its own settings, so that its runs start and stop as my systems need it.

## Context
A schedule at 08:00 must know its time zone. A run that waits for a slow system must stop, or it blocks the next starts. The scheduler, the webhooks and the run log use these settings. Sections 3.4, 6.1 and 6.4 of the architecture document apply, and sections 2 and 10 of the document of the execution engine.

## Scope
A workflow has the field `settings` beside `name`, `description` and `draft` (workflows spec). The make, `PUT`, `PATCH` and the check endpoint accept it, and a read gives it:

```json
{
  "name": "Sync tickets to CMDB",
  "settings": {
    "timeZone": "Europe/Berlin",
    "maxDurationSeconds": 600,
    "secondStart": "skip",
    "fullLog": { "enabled": true, "keepSuccessful": 2, "keepFailed": 3 }
  },
  "draft": {}
}
```

Each field is optional (assumption: the names). A field in `settings` is a **choice** of the OpenCelium user. Without a choice, the default applies:

| Field | Meaning | Permitted | Default |
|---|---|---|---|
| `timeZone` | The time zone of the schedules and of the date functions | A zone name | The time zone of the installation |
| `maxDurationSeconds` | The longest run time. A longer run fails. | A whole number from 1 to the admin limit | The admin limit |
| `secondStart` | The result of a second start | `parallel`, `wait`, `skip` | See the second start |
| `fullLog.enabled` | The run log keeps the requests and the responses | `true`, `false` | `false` |
| `fullLog.keepSuccessful` | The number of full logs of successful runs that core keeps | A whole number from 0 to the admin limit | `2` |
| `fullLog.keepFailed` | The same number for failed runs | A whole number from 0 to the admin limit | `3` |

- A **zone name** is a name of the IANA time zone database, for example `Europe/Berlin` or `UTC`. An offset, for example `+02:00`, is incorrect, because it does not know the summer time.
- A setting is not a part of `draft`. Thus a changed setting applies from the next run, without a release.

**The second start.** A second start is a start of a workflow that has an open run.

- `parallel`: the new run starts immediately.
- `wait`: the new run starts after the open run.
- `skip`: the new run does not start.

A choice applies to each start that is not a test run: from a schedule, from a webhook and from an OpenCelium user. Without a choice, a start from a schedule uses `skip`, because the next start does the same work. The 2 other starts use `wait`, because a skipped start loses the data of a webhook.

**The installation settings.** An installation admin changes them through the settings API (settings-and-secrets spec):

| Setting | Meaning | Default | Permitted |
|---|---|---|---|
| `runs.time-zone` | The time zone of the installation | No value: the time zone of the host of core | A zone name |
| `runs.max-duration-hours` | The longest run time of each workflow | `24` | 1 or more, without an upper limit |
| `runs.full-log-permitted` | A workflow can have a full log | `true` | `true`, `false` |
| `runs.max-full-logs` | The largest `keepSuccessful`, and the largest `keepFailed` | `10` | 1 or more, without an upper limit |

The names, the default `10` and the smallest values are assumptions (assumption). The last 3 settings are the **admin limits**. A choice is above an admin limit in these cases:

1. Its number is larger than the limit. For the longest run time, 1 hour of the limit is 3,600 seconds.
2. `fullLog.enabled` is `true`, and `runs.full-log-permitted` is `false`.

**A choice above an admin limit.**

- Core refuses a save with such a choice if the choice is new or changed. The `message` of the error names the limit.
- An installation admin can lower a limit later. Core then keeps the stored choice, and the limit applies to the next run. A read, and a save without a change of that choice, give a warning that names the limit (assumption: the save).
- When the limit permits the choice again, the choice applies again.
- If a default is above an admin limit, the limit applies, without a warning.
- With a workflow key, the check endpoint compares the choices with the stored workflow.

**The errors.** An unknown field and an incorrect field in `settings` give error 1 of the workflows spec. An error and a warning of a setting have the `path` of the field, for example `/settings/timeZone`, and no `alias`.

**The read and the change.**

- A read of 1 workflow gives the choices as saved, and no default. Without a choice, `settings` is `{}`. The list does not give `settings`.
- `PUT` replaces all choices. Thus a `PUT` without `settings` removes each choice.
- `PATCH` also accepts the path `/settings` and the paths below it.
- A changed setting changes the revision number (decision 40).

**The access.** `view` permits the read of the settings, and `edit` permits a change (workflows-access spec). A change of only the settings does not need `execute` on the connectors and the global variables of the workflow (assumption). Core then gives the warnings of the workflows spec.

## Acceptance criteria

### The settings of a workflow

- **WFS-01** Given a workflow with each setting, when its owner saves it, then a read must give the same settings.
  1. A workflow without a choice gives `{}`.
  2. A `PUT` without `settings` removes each choice.
  3. A `PATCH` on `/settings/timeZone` changes only that choice.
- **WFS-02** Given an offset as the time zone, when the owner saves the workflow, then core must refuse it.
  1. The error has the `path` `/settings/timeZone`.
  2. An unknown field and an unknown `secondStart` give an error.
  3. A `maxDurationSeconds` of 0 gives an error.

### The admin limits

- **WFS-03** Given a longest run time above the admin limit, when the owner saves it, then core must refuse the workflow.
  1. The `message` names the limit.
  2. A number of full logs above its limit gives the same result.
  3. The check endpoint gives the same error with 200.
- **WFS-04** Given a stored choice above a lowered limit, when the owner reads the workflow, then core must give a warning.
  1. The stored choice stays the same.
  2. A change of only the workflow name gets 200, with the warning.
  3. After a higher limit, the read gives no warning.
- **WFS-05** Given no permitted full log, when the owner sets `fullLog.enabled` to `true`, then core must refuse the workflow.
  1. A stored `true` gives a warning in a read.

### The access

- **WFS-06** Given `edit`, when an OpenCelium user changes only the settings, then the status code must be 200.
  1. A connector without `execute` gives the same result.
  2. With `view` or `execute` on the workflow, a change gets 403.
  3. With `view`, a read gives the settings.

### The installation settings

- **WFS-07** Given a new installation, when an installation admin reads the settings, then the 4 settings must have their defaults.
  1. `runs.time-zone` is `null`.
- **WFS-08** Given a zone name, when an installation admin sets `runs.time-zone`, then a read must give that zone name.
  1. An offset gets 400.
  2. `null` removes the zone name.
  3. A `runs.max-duration-hours` of 1000 gets 200, and 0 gets 400.

## Out of scope
- The effect of a setting on a run. The specs of the schedules, the webhooks, the execution engine and the run log give it.
- The masking rules of a workflow.
- The settings of a test run, for example its second start and its full log.
- The request and the response that the run log keeps for a failed node without a full log.
- The largest number of starts that wait, and the time that a start waits.
- The night of the change to or from the summer time.
- A proxy of a workflow, and a workflow that starts after a failed run.
- The life of the facts in a run log.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 13, 15, 19, 20, 22, 23, 24, 40, 41, 43, 51, 61, 62, 65, 66, 70, 72, 73 and 75.

A new decision is necessary for these questions. The architect agent drafts it:

1. The settings of a workflow outside the draft, and the installation settings that limit them.
2. A change of only the settings without `execute` on a connector. This changes a clause of decision 70.

## Open questions
1. Must a read also show what applies without a choice, for example the time zone of the installation? An OpenCelium user without the role `ADMIN` cannot read the installation settings. Assumption until the answer comes: a read gives only the choices (assumption).
2. Is `runs.time-zone` a setting of the installation or of each tenant? In the cloud mode, no OpenCelium user can change an installation setting. Assumption until the answer comes: a setting of the installation (assumption).
