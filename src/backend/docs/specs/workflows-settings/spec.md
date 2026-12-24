# Workflows settings

## User story
As an OpenCelium user, I want each workflow to have its own settings, so that its runs start and stop as my systems need it.

## Context
A schedule at 08:00 must know its time zone. A run that waits for a slow system must stop, or it blocks the next starts. The scheduler, the webhooks and the run log use these settings. Sections 3.4, 6.1 and 6.4 of the architecture document apply, and sections 2, 10 and 13 of the document of the execution engine.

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
| `timeZone` | The time zone of the schedules and of the date functions | A zone name | The time zone of the tenant |
| `maxDurationSeconds` | The longest run time. A longer run fails. | A whole number from 1 to the admin limit | The admin limit |
| `secondStart` | The result of a second start | `parallel`, `wait`, `skip` | See the second start |
| `fullLog.enabled` | The run log keeps the requests and the responses | `true`, `false` | `false` |
| `fullLog.keepSuccessful` | The number of full logs of successful runs that core keeps | A whole number from 0 to the admin limit | `2` |
| `fullLog.keepFailed` | The same number for failed runs | A whole number from 0 to the admin limit | `3` |

- A **zone name** is a name of the IANA time zone database, for example `Europe/Berlin` or `UTC`. An offset, for example `+02:00`, is incorrect, because it does not know the summer time. Core accepts the zone names of its installed Java, because the schedules calculate with the same data. Thus some old names, for example `EST`, are incorrect. A name that starts with `SystemV/` is also incorrect, because the database does not have it.
- A setting is not a part of `draft`. Thus a changed setting applies from the next run, without a release.

**The second start.** A second start is a start of a workflow that has an open run.

- `parallel`: the new run starts immediately.
- `wait`: the new run starts after the open run.
- `skip`: the new run does not start.

A choice applies to each start that is not a test run: from a schedule, from a webhook and from an OpenCelium user. Without a choice, a start from a schedule uses `skip`, because the next start does the same work. The 2 other starts use `wait`, because a skipped start loses the data of a webhook.

**The admin settings.** An admin changes them through the settings API. The first is a tenant setting, because each tenant has its own schedules (proxy spec). The 3 others are installation settings (settings-and-secrets spec):

| Setting | Meaning | Default | Permitted |
|---|---|---|---|
| `workflows.time-zone` | The time zone of the tenant | No value: the time zone of the host of core | A zone name |
| `runs.max-duration-hours` | The longest run time of each workflow | `24` | 1 or more, without an upper limit |
| `runs.full-log-permitted` | A workflow can have a full log | `true` | `true`, `false` |
| `runs.max-full-logs` | The largest `keepSuccessful`, and the largest `keepFailed` | `10` | 1 or more, without an upper limit |

The names, the default `10` and the smallest values are assumptions (assumption). The 3 installation settings are the **admin limits**. They exist because a long run holds a place of the engine, and a full log uses the database. A choice is above an admin limit in these cases:

1. Its number is larger than the limit. For the longest run time, 1 hour of the limit is 3,600 seconds.
2. `fullLog.enabled` is `true`, and `runs.full-log-permitted` is `false`.

**A host without a zone name.** The time zone of a host can be only an offset, for example `GMT+01:00`. The default is then this offset, because with `UTC` a schedule is wrong by the full offset. A read shows it in `appliedSettings`.

**A choice above an admin limit.**

- Core refuses a save with such a choice if the choice is new or changed.
- An installation admin can lower a limit later. Core then keeps the stored choice, and the limit applies to the next run. A read, and a save without a change of that choice, give a warning (assumption: the save).
- When the limit permits the choice again, the choice applies again.
- The `message` of the error and of the warning has the setting key and the number of the limit, for example "24 hours". The reason: only an installation admin can read the limit in the settings API. For a full log that is not permitted, it has only the setting key.
- If a default is above an admin limit, the limit applies, without a warning.
- With a workflow key, the check endpoint compares the choices with the stored workflow.

**The errors.** An unknown field and an incorrect field in `settings` give error 1 of the workflows spec. An error and a warning of a setting have the `path` of the field, for example `/settings/timeZone`, and no `alias`.

**The read and the change.**

- A read of 1 workflow gives 2 fields, and the list gives none of them. `settings` has the choices as saved, and no default. Without a choice, it is `{}`.
- `appliedSettings` has the **applied settings**: the choice, the admin limit or the default. The next run that is not a test run uses them. The make and `PUT` ignore this field, so a default does not become a choice.
- In `appliedSettings`, `secondStart` always has 1 value for each of the 3 kinds of start. A choice gives the 3 the same value.
- `PUT` replaces all choices. Thus a `PUT` without `settings` removes each choice.
- `PATCH` also accepts the path `/settings` and the paths below it.
- A changed choice changes the revision number (decision 40).

A read of a workflow with 1 choice:

```json
{
  "settings": { "maxDurationSeconds": 600 },
  "appliedSettings": {
    "timeZone": "Europe/Berlin",
    "maxDurationSeconds": 600,
    "secondStart": { "schedule": "skip", "webhook": "wait", "user": "wait" },
    "fullLog": { "enabled": false, "keepSuccessful": 2, "keepFailed": 3 }
  }
}
```

**The access.** `view` permits the read of the 2 fields, and `edit` permits a change (workflows-access spec). A change of only the settings does not need `execute` on the connectors and the global variables of the workflow. The reason: it sends no data of a connector to a new address (decision 70). Core then gives the warnings of the workflows spec.

**Accepted risks.**

- An OpenCelium user with `edit` and without `execute` on a connector can change each setting, and thus turn on the full log. That OpenCelium user then sees the requests and the responses of the next runs. The run log shows no secret, but a response can hold a credential that the external system shows. An installation admin can forbid the full log.
- An OpenCelium user with `view` can see the admin limits and the time zone of the tenant, through `appliedSettings` and the warnings. Without a time zone of the tenant, it is the time zone of the host, also in the cloud mode. These values give no access.
- 2 hosts of core can have different time zones. A read can then show another time zone than the next run uses, until an admin sets `workflows.time-zone`.
- On a host with only an offset, a schedule can be wrong by 1 hour in the summer, until an admin sets `workflows.time-zone`.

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

- **WFS-09** Given a workflow without a choice, when its owner reads it, then `appliedSettings` must give each default.
  1. `timeZone` is the time zone of the tenant.
  2. A choice above a lowered limit gives the limit.
  3. A `PUT` with `appliedSettings` keeps no choice from it.

### The admin limits

- **WFS-03** Given a longest run time above the admin limit, when the owner saves it, then core must refuse the workflow.
  1. The `message` has the limit.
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

### The admin settings

- **WFS-07** Given a new installation, when an admin reads the settings, then the 4 settings must have their defaults.
  1. `workflows.time-zone` is `null`.
- **WFS-08** Given a zone name, when a tenant admin sets `workflows.time-zone`, then a read must give that zone name.
  1. An offset gets 400.
  2. `null` removes the zone name.
  3. For an installation admin, a `runs.max-duration-hours` of 1000 gets 200, and 0 gets 400.

## Out of scope
- The effect of a setting on a run. The specs of the schedules, the webhooks, the execution engine and the run log give it.
- The masking rules of a workflow.
- The settings of a test run, for example its second start and its full log.
- The request and the response that the run log keeps for a failed node without a full log.
- The largest number of starts that wait, and the time that a start waits.
- The night of the change to or from the summer time.
- A proxy of a workflow, and a workflow that starts after a failed run.
- The person who changes an admin setting in the cloud mode. 2 open decisions of the architecture document have this question.
- The life of the facts in a run log.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 13, 15, 19, 20, 22, 23, 24, 40, 41, 43, 51, 61, 62, 65, 66, 70, 72, 73 and 75.

No new record is necessary.

## Open questions
None.
