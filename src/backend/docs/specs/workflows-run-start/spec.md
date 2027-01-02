# Workflows: the start of a run

## User story
As an OpenCelium user, I want core to examine and gather everything before a run, so that a run starts with complete data or fails with clear reasons.

## Context
A worker has no database, so the engine gets all data of a run at its start. An access level can change after a save, so core examines it again. Sections 3.4, 6.2 and 6.5 of the architecture document apply, and sections 1, 2 and 16 of the document of the execution engine.

## Scope
A start writes the **run record** of a waiting run. At the turn of the run ([workflows-run-limits spec](../workflows-run-limits/spec.md)), core examines the workflow and gathers the data. Then it gives 1 job message to the engine in the same process.

```http
POST /api/workflows/{key}/runs    the start of a run
GET  /api/runs/{run}              the read of a run record
```

**The start.** The request has no body. Only a test run has one (workflows-run-log spec). A session JWT is sufficient, without an RBAC role. Core examines the access of the sender. The workflows-run-limits spec gives the other points of a start.

The response has the status code 201 and the run record with `waiting`, also for a run that cannot start. Only a later read shows an error, for example:

```json
{
  "run": "r-81f2",
  "workflow": { "key": "4d1e90", "name": "Sync tickets to CMDB", "revision": 7 },
  "startedBy": { "kind": "user", "username": "ben@acme.com" },
  "requestedAt": "2030-01-02T02:00:00Z",
  "startBefore": "2030-01-02T03:00:00Z",
  "state": "failed",
  "endedAt": "2030-01-02T02:00:01Z",
  "errors": [
    { "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector", "code": "connector-not-usable", "message": "..." }
  ]
}
```

The names are assumptions (assumption). The workflows-run spec gives the other values of `state`. For a waiting run, `endedAt` is `null` and `errors` is empty. Before the turn, `workflow.revision` is `null`.

**The checks at the turn.** A run uses the access levels of the owner of the workflow (workflows-access spec). Core does all checks and gives all errors together, 100 or less. The item names in all these errors together have 10,000 characters or less (assumption). After this limit, an error has fewer names in `missing`, or it does not have the field `missing`. Thus a run record always has space in the database. 1 error fails the run, also at a node that the run possibly does not reach.

| Code | Case | Fields |
|---|---|---|
| `sender-locked` | The sender of the start is locked or deleted (workflows-run-limits spec). | None |
| `owner-locked` | The owner of the workflow is locked, has the delete mark (decision 60) or does not exist. A lock must also stop the workflows of a stolen account. | None |
| `connector-not-usable` | The connector of a node is unknown, or the owner has no `execute` on it. | `alias`, `path` |
| `values-missing` | A required item of a connector has no value. | `alias`, `path`, `missing` |
| `global-variable-not-usable` | A global variable is unknown, the owner has no `execute` on it, or its workflow limit does not contain the workflow. Also: a value of a connector breaks a rule of a reference, or a connector with a secret global variable breaks protection rule 1 or 2 (connectors-variables spec). | `alias`, `path` |
| `stop-script` | A node has a stop script from an old template file (workflows-templates-legacy-repair spec). | `alias`, `path`, `cause`, `repair` |

- `execute` on a connector is sufficient, without an access level on its invoker, as for a connector test.
- A connector that is not usable gives only `connector-not-usable` for its node, not `values-missing` (assumption). Thus the run record does not show the items of a connector that the owner cannot use.
- For a global variable in a connector, `global-variable-not-usable` also names the item in its `message`. The `path` is then the path of the connector in the node. The access level of the connector owner counts, not the one of the workflow owner. Above the limit of the item names, the `message` does not have the item (assumption). For an incorrect reference, it does not have the name of the global variable (connectors-variables spec).
- The `message` of `global-variable-not-usable` has the name of the global variable, and it is the same for each cause. 2 such names in 1 text give 2 errors. If the keys in the `path` have more than 5,000 characters together, the `path` is the path of the node (assumption). After 10,000,000 characters in the paths of a workflow, each later text also gets the path of its node.
- The sender needs no access level on these resources.
- A locked owner who is also the sender gets `sender-locked` and `owner-locked` (assumption).
- An owner with the stored role `ADMIN` has `execute` on each connector and each global variable of the tenant. Thus a save and a run follow the same rule.
- In the cloud mode, no owner passes the rule "tenant admin" (decision 41), and core does not know a lock (assumption).
- The engine examines the addresses and the place of each secret before each request (workflows-request spec).

**The data.** Section 2 of the document of the execution engine lists the content of a job message, here without start data. Core reads the data 1 time, at the turn. Thus a later change of the workflow, of a connector, of a global variable or of a setting has no effect on the run. The job message has the global proxy itself only when the workflow has a raw request node.

**A later change of the access.** An open run continues when the owner loses an access level. It also continues after a lock of the owner or of the sender, and after the delete of a connector or of the workflow (assumption). Each run with a later turn fails at the checks.

**The other reasons of a failed run.** These errors have no `alias`:

| Code | Case |
|---|---|
| `job-message-too-large` | The job message is above its size limit, or its data has more than 100 MB before the compression (assumption). |
| `start-too-late` | The run did not start before its latest start time. |
| `transport-not-available` | The settings hold a broker connection, and core cannot give the job message to the broker. Core does not use its own engine then. |
| `job-message-refused` | The engine cannot open the job message, its signature is incorrect, or its format number is unknown. |
| `data-not-readable` | Core cannot read or decrypt a secret or the start data of the run. |
| `script-not-supported` | The workflow has a script, and the installation has no script engine (workflows-scripts-run spec). |

Similar texts compress well. Thus a small job message can open to more data than core has memory, and the limit of 100 MB is a fixed value. An address, a public value and a secret count 100 bytes more, because they need more memory than their text. The same applies to the value of a global variable, and to each value in its lists and objects.

Core does not start a failed run again.

**The latest start time.** Core calculates `startBefore` from the time of the request and the setting `runs.max-wait-minutes`. At that time, a run without a turn fails, also during a restart of core. After the turn, the engine compares the time again and fails a run that did not start. Thus old runs do not all start together after a long failure.

**The settings.** An installation admin changes them through the settings API (settings-and-secrets spec). A change of the first setting applies to later starts only, and a change of the second one to later turns only.

| Setting | Meaning | Default | Permitted |
|---|---|---|---|
| `runs.max-wait-minutes` | The longest wait of a run for its start | `60` | 1 to 10080 (assumption) |
| `runs.max-job-message-size-mb` | The size of 1 job message, as the broker gets it | `15` | 1 to 100 (assumption) |

**The protection of the job message.**

- Core compresses, encrypts and signs the full job message. The engine gets the bytes that a broker gets (decision 73).
- Core makes a new key for each run and encrypts each secret of the run with it.
- The secrets are the values of the `protected` items, the proxy passwords and the secret global variables.
- The engine opens a job message only with a correct signature of core. It decrypts a secret only for a request.
- Core makes the key pair of its engine and the key pair of its signature itself. The system DEK encrypts the 2 private keys in the database (decision 14). If core cannot decrypt one, it makes no new key without a message (decision 17).
- No run record, response or application log line holds a secret, a value of a node, of a connector or of a global variable. A `message` names only aliases, keys, item names, global variable names and the settings above. The workflows-run-log spec gives the 1 response that holds values of a run, but no secret.

**The access.**

- The start needs `execute` on the workflow, and the read of a run record needs `view` on it (workflows-access spec).
- Without access to the workflow, the 2 endpoints give 404, the same as for an unknown key. With `view` only, a start gets 403.
- At a start, core reads the sender from the database. A deleted sender gets 401, and a locked sender gets 403 (users spec).
- A sender with the role `ADMIN` only in the session JWT also gets 403. This applies also with an ACL entry, but not to the owner of the workflow.
- After the delete of a workflow, its run records give 404 (assumption).
- Each endpoint uses only the workflows and the run records of the current tenant (decision 15).

**Accepted risks.**

- An open run uses a connector until its end, also after its owner lost `execute` or got a lock. Only the stop of a run ends it earlier.
- A lock stops each workflow of that OpenCelium user, until an admin removes the lock or deletes the OpenCelium user (users-delete spec).
- An owner with role mapping keeps the stored role `ADMIN` until its next login (decision 59). Only a lock or a delete stops its runs.
- A removed tenant admin can read run records until the session JWT expires (decision 56).
- An OpenCelium user with `view` sees in a run record which connectors and global variables the owner cannot use. The 2 errors for the values of a connector also show the names of items, and `global-variable-not-usable` shows the name of the global variable. The OpenCelium user sees them without access to the connector or its invoker (decisions 41, 44).
- A run record keeps the username of the sender after the delete of that OpenCelium user.
- A change of a secret at the same time as a turn can delete the secret that core must read. Then the run fails with `data-not-readable`, and the next run uses the new secret (assumption).

## Acceptance criteria

### The start

- **WRS-01** Given a correct workflow, when an OpenCelium user with `execute` starts it, then the run record must show `waiting`.
  1. The status code is 201.
  2. After the turn, a read shows the revision number.
  3. A sender without access to its connectors gets the same result.
- **WRS-02** Given only `view` on the workflow, when an OpenCelium user starts it, then the status code must be 403.
  1. Without access, a start and a read of a run record get 404.
  2. With `view`, a read of a run record gets 200.

### The checks

- **WRS-03** Given an owner without `execute` on 2 connectors, when a run gets its turn, then it must name both nodes.
  1. The state is `failed`.
  2. The same run record names a global variable that is not usable.
  3. A missing required value gives its item name.
- **WRS-04** Given a connector whose invoker the owner cannot read, when a run gets its turn, then it must start.
  1. An owner with the role `ADMIN` and no ACL entry on the connector gets the same result.
- **WRS-05** Given a locked owner, when another OpenCelium user starts the workflow, then the run must fail with `owner-locked`.

### The limits

- **WRS-06** Given a waiting run, when its latest start time comes, then the run record must show `failed` with `start-too-late`.
  1. A restart of core during the wait gives the same result.
  2. A changed `runs.max-wait-minutes` applies only to later runs.
- **WRS-07** Given a job message above its size limit, when a run gets its turn, then it must fail with `job-message-too-large`.
  1. The `message` has the setting key and the limit.
  2. A broker connection gives `transport-not-available`.
  3. Too much uncompressed data gives `job-message-too-large`.

### The protection

- **WRS-08** Given a workflow with secrets, when core makes its job message, then the bytes must show no secret.
  1. After the engine opens it, each secret is still encrypted.
  2. 2 runs of 1 workflow have different keys.
  3. No response and no application log line holds a secret.
- **WRS-09** Given a changed job message, when the engine gets it, then the run must fail with `job-message-refused`.
  1. An unknown format number gives the same result.
  2. A signature of another key gives the same result.

## Out of scope
- The execution of the nodes and the stop of a run (workflows-run spec).
- The run queue, the number of runs at the same time and the second start (workflows-run-limits spec).
- The start by a schedule or by a webhook, the start data and a test run.
- The released version of a workflow.
- The broker, the keys of a worker and a second delivery. The specs `workers` and `workers-runs` give them.
- The working files of the engine, and a run that continues after a restart (workflows-run-restart spec).
- The list of the runs, the run log, and the life of a run record.
- The execution quota.
- The masking rules of a workflow.
- The screens of the frontend.

## Decisions that apply
Decisions 4, 7, 14, 15, 17, 19, 20, 21, 24, 41, 44, 48, 56, 59, 60, 62, 63, 64, 70, 73, 75, 77 and 82.

The feature closes these open decisions:

- Engine document: the read of the invoker at the start of a run, and a change of an access level during a run.
- "ACL detailed design": the locked owner and the rule "tenant admin" at a run.
- "Payload encryption and key distribution": the key of the signature (decision 77).

## Open questions
None.
