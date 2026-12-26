# Workflows: the start of a run

## User story
As an OpenCelium user, I want core to examine and gather everything before a run, so that a run starts with complete data or fails with clear reasons.

## Context
A worker has no database, so the engine gets all data of a run at its start. An access level can change after a save, so core examines it again. Sections 3.4, 6.2 and 6.5 of the architecture document apply, and sections 1, 2 and 16 of the document of the execution engine.

## Scope
Core examines the workflow, gathers the data, writes the **run record** and gives 1 job message to the engine in the same process.

```http
POST /api/workflows/{key}/runs    the start of a run
GET  /api/runs/{run}              the read of a run record
```

**The start.** The request has no body. The run uses the last saved version of the workflow. A session JWT is sufficient, without an RBAC role. Core examines the access of the sender first, then it does the checks before the run.

The response has the status code 201 and the run record, also for a run that cannot start. The reason: a schedule has no response, so the run record shows the result of each start. A start without a free place has no run record.

```json
{
  "run": "r-81f2",
  "workflow": { "key": "4d1e90", "name": "Sync tickets to CMDB", "revision": 7 },
  "startedBy": { "kind": "user", "username": "ben@acme.com" },
  "requestedAt": "2030-01-02T02:00:00Z",
  "startBefore": "2030-01-02T03:00:00Z",
  "state": "failed",
  "endedAt": "2030-01-02T02:00:00Z",
  "errors": [
    { "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector", "code": "connector-not-usable", "message": "..." }
  ]
}
```

The names are assumptions (assumption). `state` is `waiting` or `failed`. The spec of the engine gives more states. For a waiting run, `endedAt` is `null` and `errors` is empty.

The response shows the run record from before the engine gets the job message. If the engine refuses the job message, only a read of the run record shows it (assumption). The reason: a worker refuses a job message after the end of the request.

**The checks before the run.** A run uses the access levels of the owner of the workflow (workflows-access spec). Core does all checks and gives all errors together, 100 or less. The item names in all these errors together have 10,000 characters or less (assumption). After this limit, an error has fewer names in `missing`, or it does not have the field `missing`. Thus a run record always has space in the database. 1 error fails the run, also at a node that the run possibly does not reach.

| Code | Case | Fields |
|---|---|---|
| `owner-locked` | The owner of the workflow is locked, has the delete mark (decision 60) or does not exist. A lock must also stop the workflows of a stolen account. | None |
| `connector-not-usable` | The connector of a node is unknown, or the owner has no `execute` on it. | `alias`, `path` |
| `values-missing` | A required item of a connector has no value. | `alias`, `path`, `missing` |
| `global-variable-not-usable` | A global variable is unknown, the owner has no `execute` on it, or its workflow limit does not contain the workflow. | `alias`, `path` |

- `execute` on a connector is sufficient, without an access level on its invoker, as for a connector test.
- A connector that is not usable gives only `connector-not-usable` for its node, not `values-missing` (assumption). Thus the run record does not show the items of a connector that the owner cannot use.
- The `message` of `global-variable-not-usable` has the name of the global variable, and it is the same for each cause. 2 such names in 1 text give 2 errors. If the keys in the `path` have more than 5,000 characters together, the `path` is the path of the node (assumption). After 10,000,000 characters in the paths of a workflow, each later text also gets the path of its node.
- The sender needs no access level on these resources.
- An owner with the stored role `ADMIN` has `execute` on each connector and each global variable of the tenant. Thus a save and a run follow the same rule.
- In the cloud mode, no owner passes the rule "tenant admin" (decision 41), and core does not know a lock (assumption).
- The engine examines the addresses and the place of each secret before each request (workflows-request spec).

**The data.** Section 2 of the document of the execution engine lists the content of a job message, here without start data. Core reads the data 1 time. Thus a later change of the workflow, of a connector, of a global variable or of a setting applies only to later runs. The job message has the global proxy itself only when the workflow has a raw request node.

**A later change of the access.** An open run continues when the owner loses an access level, or when an admin locks the owner. It also continues after the delete of a connector or of the workflow (assumption). The same applies to a waiting run. The next run fails at the checks.

**The other reasons of a failed run.** These errors have no `alias`:

| Code | Case |
|---|---|
| `job-message-too-large` | The job message is above its size limit, or its data has more than 100 MB before the compression (assumption). |
| `too-many-waiting` | The job messages of all waiting runs together are above their limit. |
| `start-too-late` | The run did not start before its latest start time. |
| `transport-not-available` | The settings hold a broker connection, and core cannot give the job message to the broker. Core does not use its own engine then. |
| `job-message-refused` | The engine cannot open the job message, its signature is incorrect, or its format number is unknown. |
| `data-not-readable` | Core cannot read or decrypt a secret of the run. |
| `script-not-supported` | The workflow has a script, and the engine cannot run it (workflows-scripts spec). |

Similar texts compress well. Thus a small job message can open to more data than core has memory, and the limit of 100 MB is a fixed value. An address, a public value and a secret count 100 bytes more, because they need more memory than their text. The same applies to the value of a global variable, and to each value in its lists and objects.

Core does not start a failed run again.

**The starts at the same time.** A start can use much memory before core knows the size of its job message. Thus each core instance does only 2 starts at the same time. Another start waits 5 seconds or less for a free place. Without a free place, it gets the status code 503 with the code `starts-busy`. Core then reads no workflow and keeps no run record, because each workflow in memory also needs space. Thus the response is the same for each workflow key. The 2 numbers are fixed values.

**The latest start time.** Core calculates `startBefore` from the time of the request and the setting `runs.max-wait-minutes`. At that time, core sets a waiting run to `failed`, and the engine does not start it. This also applies to a run that waits during a restart of core. Thus old runs do not all start together after a long failure.

**The settings.** An installation admin changes them through the settings API (settings-and-secrets spec). A change applies to later runs only.

| Setting | Meaning | Default | Permitted |
|---|---|---|---|
| `runs.max-wait-minutes` | The longest wait of a run for its start | `60` | 1 to 10080 (assumption) |
| `runs.max-job-message-size-mb` | The size of 1 job message, as the broker gets it | `15` | 1 to 100 (assumption) |
| `runs.max-waiting-size-mb` | The size of the job messages of all waiting runs together | `200` (assumption) | 10 to 10000 (assumption) |

The third limit keeps the waiting runs from using all memory of core. A run that started does not count. Each core instance counts only the job messages that it gave to its engine. After a restart of core, the count starts at 0.

**The protection of the job message.**

- Core compresses, encrypts and signs the full job message. The engine gets the bytes that a broker gets (decision 73).
- Core makes a new key for each run and encrypts each secret of the run with it.
- The secrets are the values of the `protected` items, the proxy passwords and the secret global variables.
- The engine opens a job message only with a correct signature of core. It decrypts a secret only for a request.
- Core makes the key pair of its engine and the key pair of its signature itself. The system DEK encrypts the 2 private keys in the database (decision 14). If core cannot decrypt one, it makes no new key without a message (decision 17).
- No run record, response or application log line holds a secret, a value of a node, of a connector or of a global variable. A `message` names only aliases, keys, item names, global variable names and the settings above.

**The access.**

- The start needs `execute` on the workflow, and the read of a run record needs `view` on it (workflows-access spec).
- Without access to the workflow, the 2 endpoints give 404, the same as for an unknown key. With `view` only, a start gets 403.
- At a start, core reads the sender from the database, the same as for a change of a workflow (workflows-access spec). A deleted sender gets 401.
- A sender with the role `ADMIN` in the session JWT gets 403 when it is locked or has no stored role `ADMIN`. This applies also with an ACL entry, but not to the owner of the workflow.
- After the delete of a workflow, its run records give 404 (assumption).
- Each endpoint uses only the workflows and the run records of the current tenant (decision 15).

**Accepted risks.**

- An open run uses a connector until its end, also after its owner lost `execute` or got a lock. A waiting run can also start then. Only the stop of a run ends it earlier.
- A lock stops each workflow of that OpenCelium user, until an admin removes the lock or deletes the OpenCelium user (users-delete spec).
- An owner with role mapping keeps the stored role `ADMIN` until its next login (decision 59). Only a lock or a delete stops its runs.
- A locked sender without the role `ADMIN` can start a run with the `execute` of an ACL entry until the session JWT expires (decision 70).
- A locked or deleted OpenCelium user, or a removed tenant admin, can read run records until the session JWT expires (decisions 56, 60, 70).
- An OpenCelium user with `view` sees in a run record which connectors and global variables the owner cannot use. `values-missing` also shows the names of required items, without access to the connector or its invoker (decisions 41, 44).
- `runs.max-waiting-size-mb` counts all tenants together. Thus 1 tenant of the cloud mode can stop the starts of the others.
- `runs.max-waiting-size-mb` also has no limit for each OpenCelium user. Thus 1 OpenCelium user can use all of it, and the runs of all others fail with `too-many-waiting`. This continues until waiting runs start, end or get to their latest start time.
- 1 OpenCelium user can use the 2 places for a start again and again. Then the starts of all others wait or get `starts-busy`. A start with very many secrets can use its place for more than 1 minute.
- A run record keeps the username of the sender after the delete of that OpenCelium user.
- A change of a secret at the same time as a start can delete the secret that the start must read. Then the run fails with `data-not-readable`, and the next start uses the new secret (assumption).

## Acceptance criteria

### The start

- **WRS-01** Given a correct workflow, when an OpenCelium user with `execute` starts it, then the run record must show `waiting`.
  1. The status code is 201.
  2. A read of the run record gives the same fields.
  3. A sender without access to its connectors gets the same result.
- **WRS-02** Given only `view` on the workflow, when an OpenCelium user starts it, then the status code must be 403.
  1. Without access, a start and a read of a run record get 404.
  2. With `view`, a read of a run record gets 200.

### The checks

- **WRS-03** Given an owner without `execute` on 2 connectors, when a run starts, then its run record must name both nodes.
  1. The state is `failed`.
  2. The same run record names a global variable that is not usable.
  3. A missing required value gives its item name.
- **WRS-04** Given a connector whose invoker the owner cannot read, when a run starts, then its state must be `waiting`.
  1. An owner with the role `ADMIN` and no ACL entry on the connector gets the same result.
- **WRS-05** Given a locked owner, when another OpenCelium user starts the workflow, then the run must fail with `owner-locked`.

### The limits

- **WRS-06** Given a waiting run, when its latest start time comes, then the run record must show `failed` with `start-too-late`.
  1. A restart of core during the wait gives the same result.
  2. A changed `runs.max-wait-minutes` applies only to later runs.
- **WRS-07** Given a job message above its size limit, when a run starts, then the run must fail with `job-message-too-large`.
  1. The `message` has the setting key and the limit.
  2. Waiting runs at `runs.max-waiting-size-mb` give `too-many-waiting`.
  3. A broker connection gives `transport-not-available`.
  4. Too much uncompressed data gives `job-message-too-large`.
- **WRS-10** Given 2 open starts, when a third start waits 5 seconds, then it must get the status code 503.
  1. The code is `starts-busy`, and core keeps no run record.
  2. If a place gets free in this time, the third start continues.
  3. A start gives its place back, whatever its result is.

### The protection

- **WRS-08** Given a workflow with secrets, when core makes its job message, then the bytes must show no secret.
  1. After the engine opens it, each secret is still encrypted.
  2. 2 runs of 1 workflow have different keys.
  3. No response and no application log line holds a secret.
- **WRS-09** Given a changed job message, when the engine gets it, then the run must fail with `job-message-refused`.
  1. An unknown format number gives the same result.
  2. A signature of another key gives the same result.

## Out of scope
- The execution of the nodes, the number of runs at the same time, the second start and the stop of a run. The spec of the engine gives them.
- The start by a schedule or by a webhook, the start data and a test run.
- The released version of a workflow.
- The broker, the worker key file and a second delivery. The spec of the workers gives them.
- The working files of the engine, and a run that continues after a restart.
- The list of the runs, the run log, and the life of a run record.
- The execution quota.
- The masking rules of a workflow.
- The screens of the frontend.

## Decisions that apply
Decisions 4, 7, 14, 15, 17, 19, 20, 21, 24, 41, 44, 48, 56, 59, 60, 62, 63, 64, 70, 73, 75 and 77.

The feature closes these open decisions:

- Engine document: the read of the invoker at the start of a run, and a change of an access level during a run.
- "ACL detailed design": the locked owner and the rule "tenant admin" at a run.
- "Payload encryption and key distribution": the key of the signature (decision 77).

## Open questions
None.
