# Workflows: the schedules: the plan

## Approach
Core keeps each schedule as a tenant document with its next time. Each core instance has 1 timer that looks for due schedules each second. A list in the system database has the earliest next time of each tenant. Thus a look goes only to the tenants with a due schedule. For a due schedule, the timer asks the dispatcher for a run, and then it writes the next time. The run queue, the second start and the limits of the runs stay in the dispatcher (architecture decision 82). The run record holds the schedule and the time, and a unique index refuses a second run for them. The cron parser of Spring calculates the times, and a small layer on top gives the rule for the night of a time change. The endpoints get their access rule from the workflow feature, because a schedule has no ACL.

## Modules and packages
All code is in `core`, because a worker has no database. `common` and `execution` do not change: the job message holds the kind of the sender as a text. Thus the 2 deployment shapes have the same schedules.

`io.opencelium.core.trigger` gets 4 parts:

| Part | Responsibility | Uses |
|---|---|---|
| `trigger.request` | The 2 endpoints of the start and the stop by an OpenCelium user, with the same behaviour | No part |
| `trigger.cron` | The cron rule: its check, its next times, and its last time before a moment. It has no database and no Spring bean. | No part |
| `trigger.schedule` | The stored schedules, their rules, their endpoints, and the contract for a moved or deleted workflow | `cron` |
| `trigger.due` | The timer, the list of the tenants, and the start of a due schedule | `cron`, `schedule` |

`trigger.schedule` must tell the list of the tenants each earlier next time. Thus it declares the contract for this, and `trigger.due` implements it (design guide rule 6).

The dependencies stay `trigger` → `dispatch` → `monitoring` → `workflow`. The feature declaration of `trigger` also gets `authz` (for the rule "tenant admin"), `tenant`, `tenant::json`, `workflow`, `workflow::triggers`, `dispatch::triggers` and `user::username-lookup`.

## Decisions

1. **The mechanism that starts the runs at their time.** Options: (a) a timer of core with the next times in MongoDB. (b) Quartz with a store for MongoDB. (c) JobRunr. Recommended: (a). The cluster mode of Quartz needs an SQL database, and its stores for MongoDB are forks without a clear maintainer. The free form of JobRunr supports up to 100 recurring jobs and has no pause. The run queue already has the limits and the restart, so (b) and (c) bring a second queue. The price: core owns the code for a crash and for 2 core instances.
   Held by: test SCH-06, SCH-08.
2. **The place of the schedules in `core`.** Options: (a) parts of `core.trigger`. (b) a new feature `core.schedule`. Recommended: (a), because architecture section 3.4 gives the triggers this package. The webhooks need the same start and the same access rule.
   Held by: build: the feature boundaries.
3. **The search for the due schedules of all tenants.** In the cloud mode, each tenant can have its own database. Options: (a) a list in the system database with the earliest next time of each tenant. (b) a look into each database. (c) all schedules in the system database. Recommended: (a), the pattern of the tenants with waiting runs. With (b), 1,000 tenants give 1,000 queries each second. With (c), tenant data leaves the database of the tenant (decision 11). The list is the scheduler state of decision 11, and an entry holds only the tenant ID, a time and a random mark. Core writes the entry before and after each write of an earlier next time. The first write covers a crash, and the second one covers a look between the 2 writes.
   Held by: build: only 1 class of `trigger.due` is outside the rule for the tenant documents. Test: a crash and a look between the writes.
4. **1 run for each time.** Options: (a) the start first, with a unique index on the schedule and the time. (b) the next time first, then the start. (c) a lock with an end time. Recommended: (a). After a crash between the 2 writes, core tries again, and the index refuses a second run. With (b), a crash loses the run. With (c), a slow core instance can lose its lock and still start. The write of the next time has a condition on the old one, so 2 core instances count a skipped start 1 time. A refused start first looks for a run of the same time, because the other core instance can be the reason.
   Held by: test SCH-06, SCH-07, with 2 core instances.
5. **The operations without an examination of a sender.** They are the start by a schedule and the read of the time zones for the timer. Options: (a) published types with their own names, `dispatch::triggers` and `workflow::triggers`. (b) more operations on the open types of the 2 features. Recommended: (a). A wrong use of the start opens each workflow of the tenant. With the names, the build permits them to `core.trigger` only, the same as `workflow::runs`.
   Held by: build: the rule on the names of a feature, with the 2 new names.
6. **The facts `lastRun` and `failedInSequence`.** Options: (a) a calculation from the run records at a read. (b) the end of a run writes them into the schedule. Recommended: (a). A run of a lost process gets its end only at a read, so with (b) the count is wrong after a crash. The spec limits the run records of 1 read, and an index gives them.
   Held by: test SCH-06.
7. **The calculation of the times.** Options: (a) the cron parser of Spring with a layer for the time zone. (b) the library cron-utils. (c) a parser of core. Recommended: (a). The parser is in the project, and it knows each form of the spec. Its own time zone calculation skips the day in the spring and gives 2 runs in the autumn. Thus the layer gives the parser a time without a zone, and finds the moment itself. For a rule with `*` as its hour, the layer gives the parser a time with a fixed offset. After each change of the clock, it uses the new offset. A trial with Spring 7.0.9 gave the results of SCH-09, also for a change of 30 minutes. Option (b) is a new dependency.
   Held by: test SCH-02, SCH-03, SCH-09.

## Interfaces and contracts

**The endpoints.** The group "Schedules" in the OpenAPI document. Each one needs a session JWT, and the access level is the one on the workflow:

| Method and path | Purpose | Access level |
|---|---|---|
| `POST /api/schedules` | The make | `edit` |
| `GET /api/schedules` | The list; `all=true` needs the rule "tenant admin" | `view` |
| `GET /api/schedules/{key}` | The read | `view` |
| `PATCH /api/schedules/{key}` | The change | `edit` |
| `DELETE /api/schedules/{key}` | The delete | `edit` |
| `POST /api/schedules/switch` | More than 1 on or off | `edit` on each |
| `POST /api/schedules/delete` | The delete of more than 1 | `edit` on each |
| `POST /api/schedules/preview` | The next times | `view` |

The run record gets the second form of `startedBy`, also in the OpenAPI document.

**The published types, by responsibility:**

- `workflow::triggers`, 5 reads: 1 workflow for a given access level, all workflows of an OpenCelium user, and the applied time zones for the timer. The fourth read gives the tenant admin all workflows of the tenant. The fifth read is for a write on more than 1 schedule. It gives the workflows of a list of workflow keys, or the keys that core must refuse.
- `workflow::triggers`, the contract for the schedules of a workflow: switch off before a move, and delete after the delete of the workflow. The workflow feature calls it before the steps of the move, and `trigger.schedule` implements it.
- `workflow::runs`, 1 more read: the name and the revision number of a workflow, for a start without a sender.
- `dispatch::triggers`: the start at a time of a schedule. Its results are: started, repeated, skipped, run queue full, and no workflow.
- `core.monitoring`: a run record with a schedule in place of a sender, and the facts of the runs of given schedules.

**The run without a sender.** The run record of a schedule has no user ID. The turn accepts such a run only with the kind `schedule`, and only then it leaves out the check `sender-locked`.

**The collections.**

- `schedules`: tenant documents. The indexes: the tenant with the workflow; the tenant with `enabled` and the next time. Each write changes only its own fields, so a change by an OpenCelium user keeps the count and the next time of the timer.
- `schedule_times`: data of the installation (decision 3).
- `runs` gets a unique, partial index on the tenant, the schedule and the time.

**The settings and the bootstrap properties.** None. The interval of the timer is a fixed value, because the spec gives the limit. No new dependency.

## Test strategy

| Criteria | Kind of test |
|---|---|
| SCH-01, SCH-04, SCH-05 | Full application, with 3 OpenCelium users: `edit`, `view` and no access |
| SCH-02, SCH-03, SCH-09 | Unit tests of `trigger.cron` with a table of rules, zones and moments. 1 full-application test for each status code |
| SCH-06, SCH-08 | Full application with a clock that the test moves, also with 2 core instances |
| SCH-07 | The same, with recorded job messages, so that a run stays open. Runs of a schedule fill the run queue. |

More tests:

- **The cron layer:** Berlin, New York, Lord Howe Island (a change of 30 minutes) and a zone without a change. For each rule and each day of 2 years, the times grow, and none is there 2 times.
- **A crash:** the start succeeds, and the write of the next time fails. The next look starts no second run.
- **The cloud mode:** 2 tenants in 2 databases. No schedule starts a workflow of the other tenant. When the database of 1 tenant fails, the other tenant starts.

The tests use the clock, the second core instance, the cloud start and the recorded job messages of `testsupport`. A new helper there sends the requests of a schedule.

## Risks

| Risk | How the plan handles it |
|---|---|
| Many schedules have the same time, for example midnight. | A look starts up to 10 schedules at the same time. A load test with 500 schedules gives the real delay, and the spec accepts it. |
| A database without an answer holds the other tenants. | The look at a tenant has its own thread, and 1 tenant has 1 look at a time. |
| After a long downtime, a schedule for each second has millions of missed times. | Each step of the search for the last time up to now halves the time that is left. |
| During an upgrade, an old core instance gives a run of a schedule no turn, and its read of the run record fails. | A new core instance gives the turn and reads it. |
| A crash during a switch of 100 schedules leaves some of them on. | No transaction (design guide rule 3). The same request again completes the switch. |
| A switch-off comes between the read of a due schedule and its start. | This 1 run starts, with a `dueAt` before the switch. |
| 2 core instances start 1 time, and the open run of the workflow ends between them. | In rare cases, `skipped` counts a time that has a run. No run is lost or doubled. |
| A crash between the 2 deletes leaves a schedule without its workflow. | A read gives 404. The timer deletes the schedule at its next time. A schedule that is off stays, without an effect. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Architecture section 3.4 has a row for the schedules. The rows of the triggers, the Execution Dispatcher, the run records and the workflow storage agree with it.
- Architecture sections 6.3 and 6.9 name `schedule_times`.
- The engine document names the kind `schedule`.
- The PR text has the results of 2 load tests: 500 schedules at 1 time, and their list with 100,000 run records.
