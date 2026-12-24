# Workflows settings: the plan

## Approach
The workflow feature gets 1 more part: the settings. The part declares the 4 admin settings, reads their values and calculates the applied settings. A workflow document holds only the choices. The rules of a workflow examine the choices together with the nodes. For this, the caller gives them the admin limits and the stored choices. Each response with a workflow gives the choices and the applied settings, from 1 calculation. The engine gets the result of the same calculation, so a run that is not a test run does what the read shows.

## Modules and packages

| Package | Content |
|---|---|
| `core.workflow.settings` | The definitions of the 4 admin settings, the read of their values, and the calculation of the applied settings |
| `core.workflow.shared` | The choices, the applied settings and the values of the admin settings. The check of a zone name. The 2 fields of the read form |
| `core.workflow.rules` | The rules for the fields of `settings`, and for a choice above an admin limit |
| `core.workflow.store` | The field `settings` of the workflow document, and the 2 fields in each read form |
| `core.workflow.edit` | The path `/settings` of `PATCH` |
| `core.settings` | 2 more reads for a feature: a truth value, and a text that can have no value |

- The part is in `core`, because it reads the settings and the workflow documents. The engine gets a result without a rule, so `execution` and `common` get nothing. The 2 deployment shapes have the same behaviour.
- The part `store` uses the parts `settings` and `rules`. These 2 parts use `shared`, and they do not use each other.
- The feature declaration of `core.workflow` gets the settings feature, `core.settings` (decision 36). The settings feature does not use `core.workflow`, so there is no dependency cycle.

## Decisions

1. **The feature that declares the admin limits.** The setting group `runs` has the limits of a run, and `core.dispatch` declares them. Which feature declares the 3 admin limits? Options:
   - (a) `core.workflow`, together with `workflows.time-zone`.
   - (b) `core.dispatch`, and `core.workflow` uses it.
   - (c) `core.dispatch`, through a contract that `core.workflow` declares.

   Recommended: (a). Each save and each read of a workflow uses the limits. The dispatcher reads the workflow of a run, so option (b) makes a dependency cycle (decision 36). Option (c) adds a contract with 1 implementation. The setting registry permits 2 features in 1 setting group.

2. **The settings in the job message.** The job message holds the settings of the workflow and the limits (decision 73). In which form do the 4 settings go to the engine? Options:
   - (a) The applied settings, which core calculates.
   - (b) The choices, the admin limits and the time zone of the tenant. The engine calculates the applied settings.

   Recommended: (a). The read and the run use the same rule from 1 place. With option (b), the job message has more parts. The rule must also be in a lower module, because core uses it for the read. The feature of the engine puts the applied settings into the job message.

<!-- -->

6. **The stored form of the choices.** How does the workflow document hold the choices? Options:
   - (a) 1 object with a fixed type for each field, only with the choices.
   - (b) The JSON value of the body, as for the draft.

   Recommended: (a). The fields are fixed, and the calculation gets each value with its type. A document without this object has no choice, so a stored workflow needs no migration. An empty `fullLog` holds no choice, so core does not keep it.

## Interfaces and contracts

**The endpoints.** The feature adds no endpoint. The access levels follow WFS-06 and decision 70.

| Endpoint | Difference |
|---|---|
| `POST /api/workflows`, `PUT /api/workflows/{key}` | They accept `settings` and ignore `appliedSettings`. |
| `PATCH /api/workflows/{key}` | It accepts `/settings` and the paths below it, also in `from`. |
| `POST /api/workflows/check` | It gives the errors and the warnings of the settings. |
| `GET /api/workflows/{key}`, and the responses of the make and of the 2 changes | They give `settings` and `appliedSettings`. |

**A patch below `/settings`.** The patch operates on the read form. `settings` is always there, so an `add` on `/settings/timeZone` works without a choice. An `add` below `/settings/fullLog` fails when the read form has no `fullLog` (RFC 6902).

**The rules of the fields.**

- The codes of an incorrect field are those of a node: `unknown-field`, `wrong-type`, `outside-limits` and `invalid-value`. A JSON `null` gives `wrong-type`, as in a node.
- The new code `above-admin-limit` is for a choice above an admin limit (WFS-03, WFS-04, WFS-05). Each other code has 1 fixed message. For this code, the rule makes the message from the setting key and the limit. These 2 are no value of the workflow, so an error shows no value of the workflow.
- The rules compare each choice alone with the stored one, also in `fullLog`. A make has no stored choice.
- The rules examine the settings before the draft. A response has 100 errors and 100 warnings or less, so the findings of the nodes cannot hide a finding of a setting.
- `maxDurationSeconds` is a 64-bit number, because the largest admin limit is 7,730,941,129,200 seconds. A larger number is above the admin limit.

**The applied settings.** 1 operation calculates them from the choices, the values of the admin settings and the time zone of the host. The time zone of the host is a collaborator, so a test controls it. It is the time zone that Java reads from the host. Java loses the summer time of a host with its own rule, for example `CET-1CEST,M3.5.0,M10.5.0/3`, and gives `GMT+01:00`.

**The check of a zone name.** The setting and the choice use the same check. It reads the list of the installed Java at each check, so an update of Java brings the new names.

**The admin settings.** Core can reach the database without the 4 values, and they give no access. Thus each one is a runtime setting (section 6.4). The spec gives their keys, owners, defaults and limits.

- `workflows.time-zone` has its own setting group, because core refuses a change with settings of the 2 owners (decision 51). It is a text with a rule of the feature for the zone name. Its definition has no default. The settings service does not keep a value that is equal to the default. With the time zone of the host as the default, core would lose the choice of the admin.
- For a number "without an upper limit", the largest number is 2,147,483,647, the end of the number type of a setting.

**The 2 new reads of a setting.** Each one goes to the database at each call, as the read of a number does. Thus a change is visible at the next save and at the next read, on each core instance. The read of a text refuses the setting type of a secret.

The feature adds no bootstrap property, no transport change and no dependency.

## Test strategy
The full-application tests use the requests and the stored workflows of `testsupport`. The workflow fixture gets a workflow with each setting.

| Criterion | Test |
|---|---|
| WFS-01 | Unit: the rules with each field, and a patch on each path. Full application: the make, `PUT`, `PATCH`, the read, the list, the revision number, the move to a new owner, and a stored document without the object. |
| WFS-02 | Unit: each field with a wrong type, with the numbers at its limits, and with each form of a time zone. Full application: 1 error with its `path` and without `alias`. |
| WFS-03, WFS-05 | Unit: each limit, the number above it, and a number above 64 bits, for a new, a changed and an unchanged choice, with the message. Full application: the save and the check endpoint, with and without a workflow key. |
| WFS-04 | Full application: a lower limit, the read, a change of the name, and a higher limit. |
| WFS-06 | Full application: a second OpenCelium user with each access level, and a connector without `execute`. |
| WFS-07, WFS-08 | Full application: the settings API as each of the 2 admins. Unit: the 2 new reads of a setting. |
| WFS-09 | Unit: each setting with a choice, an admin limit and a default, also a default above a limit and a host with an offset. Full application: the time zone of the tenant, and a `PUT` of a full read form. |

## Risks
The spec has the accepted risks of the behaviour.

| Risk | How the plan handles it |
|---|---|
| An admin limit changes during a save. | Core can keep a choice above the new limit. The next read gives the warning, and the limit applies to the next run. |
| An HTTP client that does not know `settings` sends a `PUT` and removes the choices. | WFS-01 wants this. An HTTP client that sends the full read form keeps them. |
| After a change to an older Java, a stored zone name is unknown. | The read does not examine the stored zone name, so it does not fail. The next save gives an error for it. |
| A worker has an older Java than core, so it does not know an accepted zone name. | This feature sends no time zone to an engine. The feature of the engine decides the result, with the open decision on the dates (section 17 of the engine document). |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Sections 3.4, 6.1 and 6.4 of the architecture document have the settings. Sections 2, 10 and 13 of the engine document have them too.
- The workflows spec and the workflows-access spec name the 2 fields, the path of `PATCH`, and the change of only the settings.
- The feature of the engine gets 2 inputs. The job message holds the applied settings. Its time zone is a zone name of the Java of core, or the offset of a host.
