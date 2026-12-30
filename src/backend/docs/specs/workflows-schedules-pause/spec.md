# Workflows: the pause of all schedules

## User story
As an admin, I want to pause all schedules with 1 setting, so that no schedule starts a run during maintenance.

## Context
An admin can switch off many schedules with the workflows-schedules spec. But after the maintenance, nobody knows which schedules were on before. This feature adds a pause that keeps the switch of each schedule. Sections 3.4 and 6.4 of the architecture document apply.

## Scope
The tenant setting `workflows.schedules-paused` pauses all schedules of 1 tenant. Its values are `true` and `false`, and its default is `false`. An OpenCelium user with the rule "tenant admin" changes it through the settings API (decisions 51 and 66):

```http
PATCH /api/settings
{ "workflows": { "schedules-paused": true } }
```

**During a pause.**

- No schedule of the tenant starts a run. The schedules of the other tenants continue.
- A change of the setting applies after 2 seconds or less, also with more than 1 core instance (assumption).
- The pause does not change `enabled` of a schedule.
- `skipped` does not count the times of a pause, because the admin wants no run at these times (assumption).
- All requests of the workflows-schedules spec work as usual. Thus an OpenCelium user can repair a schedule before the pause ends. A schedule that is made or switched on during a pause also waits for its end.
- The pause applies only to the starts by a schedule. An OpenCelium user and a webhook can still start a run.
- The pause has no effect on a run that waits or is open. A switch of 1 schedule has the same rule.

**After a pause.** Each schedule that is on starts at its next time. The times of the pause give no late run, because many late runs at the same moment can overload the external systems. This also applies when core stops and starts again during the pause.

**The read form.** The read form of a schedule has the additional field `paused`. It has the value of the setting, so it is equal for all schedules of a tenant. During a pause, `nextRunAt` is `null`, because no time is certain (assumption). Thus an OpenCelium user sees why a schedule that is on starts no run. The preview gives the next times as usual.

**Accepted risks.**

- In the cloud mode, no OpenCelium user passes the rule "tenant admin" (decision 41). Thus nobody can change the setting there.
- An admin can forget the end of the pause. Then no schedule starts, and OpenCelium sends no message.
- Each OpenCelium user with `view` on a workflow with a schedule sees that the tenant has a pause.
- Core does not log who changed the setting. The same applies to each other setting.
- A time some seconds before or after a change of the setting can still follow the old value.
- The installed Java can have no data for the time zone of a workflow. Then a schedule of that workflow can start 1 late run after the pause and the repair.

## Acceptance criteria

- **WSP-01** Given a schedule that is on, when an admin pauses all schedules, then its next time must start no run.
  1. A start by hand still works.
  2. `skipped` stays the same.
  3. The schedules of another tenant still start.
  4. Without the rule "tenant admin", the change gets 403.
- **WSP-02** Given a pause with missed times, when an admin ends it, then schedules must start at their next time only.
  1. A new start of core during the pause gives the same result.
  2. A schedule that was off stays off.
- **WSP-03** Given a pause, when an OpenCelium user reads a schedule, then `paused` must be `true`.
  1. `nextRunAt` is `null`, and `enabled` stays the same.
  2. The list gives the same values.
  3. After the pause, `paused` is `false`, and `nextRunAt` has the next time.

## Out of scope
- The pause of the webhooks, and the pause of all starts.
- The pause of the schedules of 1 OpenCelium user. The switch of the workflows-schedules spec does this.
- A pause with a start time or an end time.
- The stop of the runs that wait or are open.
- A change of the setting in the cloud mode.
- The screens of the frontend.

## Decisions that apply
Decisions 15, 41, 43, 51, 66 and 82.

The feature closes no open decision.

## Open questions
None.
