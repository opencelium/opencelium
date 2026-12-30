# Workflows: the schedules

## User story
As an OpenCelium user, I want a workflow to start at fixed times, so that my systems stay equal without my work.

## Context
Most workflows must run each night or each few minutes, also when nobody is logged in. A schedule is a trigger, and its runs use the run queue. Sections 3.4, 6.1, 6.3 and 6.7 of the architecture document apply, and sections 1 and 2 of the [engine document](../../execution-engine-arch.md).

## Scope
A **schedule** belongs to 1 workflow and starts its runs. A workflow can have many schedules.

```http
POST   /api/schedules            the make
GET    /api/schedules            the list
GET    /api/schedules/{key}      the read
PATCH  /api/schedules/{key}      the change
DELETE /api/schedules/{key}      the delete
POST   /api/schedules/switch     more than 1 schedule on or off
POST   /api/schedules/delete     the delete of more than 1 schedule
POST   /api/schedules/preview    the next times of a cron rule
```

The names are assumptions (assumption). The body of a make:

```json
{ "workflow": "4d1e90", "name": "Each night", "cron": "0 30 2 * * *", "enabled": true }
```

- `workflow` is the workflow key. `PATCH` does not accept it, because the runs of a schedule belong to 1 workflow (assumption).
- `name` has 1 to 100 characters and no control character. 2 schedules can have the same name (assumption).
- `cron` is the cron rule. Only `enabled` is optional, with the default `true` (assumption).

`PATCH` changes only the fields in its body. A JSON `null` is the same as a missing field (assumption). A schedule has no revision number, because it has no ACL (decision 40). Thus the last change applies. An incorrect or unknown field gets the status code 400 with the code `invalid-schedule`, and `errors` names it. A body larger than 64 KB gets 413 (assumption).

**The cron rule.** It has 6 fields: second, minute, hour, day of the month, month and day of the week.

- A field accepts `*`, numbers, lists, ranges and steps. The 2 day fields also accept `?` and `L`. The day of the month accepts `W`, and the day of the week accepts `#`.
- For the day of the month, `LW` is the last day from Monday to Friday, and `L-1` to `L-27` count back from the last day. `W` follows a day from `1` to `27`, because `LW` is for the end of the month (assumption).
- For the day of the week, `L` follows a day. Thus `5L` is the last Friday of the month. After `#`, only `1` to `5` are correct (assumption).
- For the day of the week, `1` is Monday, and `0` and `7` are Sunday. `MON` to `SUN` are also correct, and `JAN` to `DEC` for the month, also in lower case (assumption).
- With a day of the month and a day of the week, both must agree. Thus `0 0 8 13 * FRI` is each Friday the 13th.
- 5 or 7 fields, a short form such as `@daily` and more than 500 characters are incorrect (assumption). The same applies to a rule without a time in the next 10 years, for example February 30.
- The time zone is the applied `timeZone` of the workflow (workflows-settings spec). After a changed time zone, `nextRunAt` stays, and the times after it follow the changed time zone. A changed `cron` and a switch calculate `nextRunAt` again. A `cron` or an `enabled` with the stored value is no change, and `nextRunAt` stays (assumption).

**The preview.** The body has `workflow` and `cron`. The response has `timeZone` and the next 5 times in `nextTimes`, and core keeps nothing. Thus an OpenCelium user sees a wrong rule before the save. A rule with fewer times in the next 10 years gives fewer (assumption).

**The read form.**

```json
{
  "key": "7c20e1",
  "workflow": { "key": "4d1e90", "name": "Sync tickets to CMDB" },
  "name": "Each night",
  "cron": "0 30 2 * * *",
  "timeZone": "Europe/Berlin",
  "enabled": true,
  "paused": false,
  "nextRunAt": "2030-01-03T01:30:00Z",
  "lastRun": { "run": "r-81f2", "requestedAt": "2030-01-02T01:30:00Z", "state": "completed" },
  "failedInSequence": 0,
  "skipped": { "count": 40, "lastAt": "2030-01-01T10:05:00Z", "code": "run-skipped" },
  "access": "edit"
}
```

- `nextRunAt` is `null` when the schedule is off. It is also `null` when a schedule is switched on later and its cron rule has no more time in the next 10 years (assumption).
- `paused` is `true` during a pause of all schedules of the tenant. `nextRunAt` is then `null` (workflows-schedules-pause spec).
- `lastRun` is its newest run, or `null`.
- `failedInSequence` is the number of its failed runs after its last completed run (assumption). A run that waits, is open or was stopped does not count and does not end the sequence (assumption). Core examines only the newest 100 runs, so 100 means 100 or more (assumption).
- `lastRun` and `failedInSequence` leave out a damaged run record, and an application log line gives its run ID (assumption). Thus 1 damaged run record does not hide the list.
- `access` is the access level of the sender on the workflow.

The list gives this form, without pages. `workflow=4d1e90` gives the schedules of 1 workflow, and `all=true` works as for the workflows. With the 2 parameters together, the list gives only the schedules of that workflow (assumption). The order is by workflow name, schedule name and schedule key, and the 2 names are not case-sensitive (assumption).

**The start.** At each time of a schedule that is on, core starts 1 run as in the workflows-run-limits spec. During a pause of all schedules, it starts none (workflows-schedules-pause spec).

- Core writes the run record 2 seconds or less after the time (assumption). `requestedAt` is the moment of this write, and `startBefore` counts from it.
- The run uses the last saved version of the workflow and the access levels of its owner. A release is an additional step that is easy to forget.
- The start has no sender. Thus the check `sender-locked` does not apply, but `owner-locked` applies.
- In the run record, `startedBy` is `{"kind": "schedule", "schedule": "7c20e1", "name": "Each night", "dueAt": "..."}`. `dueAt` is the time of the cron rule (assumption).
- 1 time never gives 2 runs, also with 2 core instances and after a crash.
- After an upgrade, the installed Java can have no data for the time zone of a workflow. Then the schedule starts no run, and `nextRunAt` stays. After the repair, it starts 1 late run (assumption).

**A skipped start.** The second start `skip` and a full run queue can refuse a start. Core does not try it again and keeps no run record, because a schedule for each second fills the database with them. `skipped` counts these starts and shows the last one, with `run-skipped` or `too-many-waiting`. `lastAt` is the moment of the refusal, not the time of the cron rule (assumption). Before the first one, `count` is 0 and the 2 other fields are `null`. A changed `cron` or `enabled` sets the 3 fields back to these values (assumption).

**A downtime.** When core does not run or cannot reach the database, times pass without a start. A time without a start is a missed time after 2 seconds (assumption). After the downtime, each schedule with 1 or more missed times starts 1 late run. Thus the systems become equal again, without many equal runs. `dueAt` is then the last time of the schedule up to the start of this run (assumption).

**The night of a time change.** A rule with `*` as its hour follows the elapsed time, for example each 30 minutes. For each other rule, the clock of the time zone counts:

- A time that the clock jumps over runs at the first moment after the jump, for example at 03:00 for 02:30. All times at that moment together give 1 run.
- A time that the clock shows 2 times runs only the first time.

**The switch and the delete.** `POST /api/schedules/switch` has the body `{"keys": ["7c20e1"], "enabled": false}`, and `POST /api/schedules/delete` has only `keys`.

- Each accepts 1 to 100 schedule keys. A schedule key that the body names 2 times counts 1 time.
- An unknown schedule key gives 404. If all are known, 1 without `edit` gives 403. The response names these schedule keys, and core changes nothing.
- A switch examines the access again before each write (assumption). If the access level is then too low, the response is 403 with the schedule key, and the earlier writes stay. A schedule without access counts as deleted by another request: core skips it. The status code is 204, or 404 when core wrote no schedule.
- A schedule that is on again starts at its next time, without a late run.
- A change, a switch or a delete has no effect on a run that waits or is open.

**The access.** A schedule has the access of its workflow. `view` permits the read, the list and the preview. `edit` permits each other request, because a schedule is a part of the work on a workflow.

- A schedule exists only for its tenant (decision 15). A session JWT is sufficient, without an RBAC role (assumption).
- Without access to the workflow, the status code is 404, as for an unknown schedule key. With an access level that is too low, it is 403. They come before 400, but a body without a workflow key gets 400. A body that is too large or is not 1 JSON object gets its error first (assumption).
- For each request that needs `edit`, core reads the sender from the database (workflows-access spec). It examines the sender and the access level again directly before the write. The reason: a run of a schedule has no sender, and thus it continues after a lock.
- Each such successful request writes 1 application log line with the schedule keys, the workflow keys and the username of the sender (assumption). A list request that fails after some writes also writes this line, for the written schedules (assumption). Thus an admin finds the schedules of a stolen account.

**The workflow of a schedule.** The delete of a workflow deletes its schedules. The move of a workflow to a new owner (decision 60) first switches its schedules off. An application log line gives the schedule keys and the workflow keys (assumption). The reason: the new owner can be an admin with access to each connector. Thus a schedule starts no run for the new owner until an OpenCelium user with `edit` switches it on.

**Accepted risks.**

- A half-finished workflow that is saved also runs, if nobody switches its schedules off.
- A schedule that always fails continues, and OpenCelium sends no message.
- No shortest distance between 2 times and no largest number of schedules exist. Many short schedules can fill the run queue of the tenant and the database.
- A schedule continues after its OpenCelium user loses `edit` or gets a lock, because it belongs to the workflow.
- After a move, an OpenCelium user with `edit` can switch a schedule on or make one before the new owner examines the workflow. A run that waits during the move also starts for the new owner. The same applies to a run that the timer starts during the move, and to a switch-on or a make of the deleted OpenCelium user, when its delete starts directly before the write (assumption). The confirmation of a moved workflow repairs the 4 cases.
- After a downtime, many late runs start together, and a night run can start during the day. Some can fail with `start-too-late`.
- When some hundred schedules have the same time, some of their runs start later than 2 seconds after it.
- After a changed time zone, 1 run still starts at the time of the old one. A monthly schedule can do this 1 month later.
- A rule with `*/2` as its hour has 1 distance of 3 hours in the autumn night.
- Core instances with different clocks can start a run some seconds too early or too late.

## Acceptance criteria

### The schedule

- **SCH-01** Given `edit` on a workflow, when an OpenCelium user makes a schedule, then a read must show its next time.
  1. The status code is 201.
  2. With only `view`, a make gets 403, and a read gets 200.
  3. Without access, a make and a read get 404.
- **SCH-02** Given a daily cron rule, when an OpenCelium user reads its preview, then the response must give 5 times.
  1. They are the next times in the time zone of the workflow.
  2. The list shows no new schedule.
- **SCH-03** Given an incorrect cron rule, when an OpenCelium user makes a schedule, then the status code must be 400.
  1. `errors` names `cron`.
  2. A rule with 5 fields and February 30 give this result.
  3. A change and the preview give this result.
- **SCH-04** Given 2 schedules that are on, when an OpenCelium user switches both off, then no schedule must start a run.
  1. After the next switch, each one starts at its next time only.
  2. An unknown schedule key gets 404, and nothing changes.
  3. The delete gives the same 404.
- **SCH-05** Given a schedule that is on, when its workflow gets a new owner, then the schedule must be off.
  1. An OpenCelium user with `edit` can switch it on.
  2. After the delete of the workflow, its schedules get 404.

### The start

- **SCH-06** Given a schedule that is on, when its time comes, then core must start 1 run of the workflow.
  1. `startedBy` names the schedule, and `lastRun` names the run.
  2. 2 core instances also start 1 run.
  3. After 3 failed runs, `failedInSequence` is 3.
- **SCH-07** Given `skip` and an open run, when the time of a schedule comes, then `skipped` must count the start.
  1. Core keeps no run record.
  2. A full run queue gives the code `too-many-waiting`.
- **SCH-08** Given 3 missed times of a schedule, when core starts again, then the schedule must start 1 late run.
  1. A schedule that is off starts none.
  2. The next run starts at its usual time.
- **SCH-09** Given a rule for 02:30 each day, when the clock changes that night, then core must start 1 run.
  1. In the spring, the run starts at 03:00.
  2. In the autumn, it starts at the first 02:30.
  3. A rule for each 30 minutes continues each 30 minutes.

## Out of scope
- The pause of all schedules of a tenant (workflows-schedules-pause spec).
- The webhooks and the start data. Later, a schedule can give its workflow fixed values.
- The list and the history of the runs.
- A message after a failed run, and an automatic switch-off after many failed runs.
- Holidays, and the first and the last day of a schedule.
- The migration. It must convert the day numbers and the year field of an OpenCelium 5 cron rule.
- The confirmation of a moved workflow.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 11, 15, 16, 19, 22, 23, 40, 41, 43, 55, 56, 60, 70, 73, 82 and 83.

The feature closes no open decision.

## Open questions
None.
