# Global variables

## User story
As an OpenCelium user, I want to keep a value under a name, so that all my workflows can use it and I change it in 1 place.

## Context
A workflow can hold the reference `{#global.limit}` (workflows spec), but core has no place for that value. A `request` node also has no safe place for its credential. Sections 3.4, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Each endpoint uses only the global variables of the current tenant (decision 15). A session JWT is sufficient, but the make needs the role `MEMBER` or `ADMIN`.

```http
POST   /api/global-variables                the make
GET    /api/global-variables                the list
GET    /api/global-variables/{key}          the read
PATCH  /api/global-variables/{key}          the change
DELETE /api/global-variables/{key}          the delete
PUT    /api/global-variables/{key}/access   the share
GET    /api/global-variables/{key}/access   the read of the ACL entries
```

**The make.** A name and a value are sufficient:

```json
{ "name": "defaultTeam", "value": "Support" }
```

Then only its owner and the tenant admin can use the global variable, in each workflow and in each connector. The body can have these fields:

| Field | Value | Default |
|---|---|---|
| `name` | An ID of the invoker-format spec. It is unique in the tenant, not case-sensitive. | Necessary |
| `value` | Each JSON value, also `null`, with the limits of a draft (workflows spec) | Necessary |
| `description` | A text of 1,000 characters or less | `null` |
| `workflows` | The **workflow limit**: 1 to 100 workflow keys. Only these workflows can use the global variable, and no connector can use it. | `null`: each workflow |
| `secret` | `true` makes a **secret global variable** | `false` |
| `addresses` | 1 to 20 addresses with the address rules of the connectors-test spec, for example `https://chat.example.com`. A host has 253 characters or less. A request can send the secret only to them. | Necessary for a secret, else not permitted |

Each limit is a fixed value. The sender must have access to each new workflow key of `workflows`. The workflow limit gives no access level. A deleted workflow stays in the workflow limit, so its delete does not open the global variable to other workflows.

**The number.** An OpenCelium user can make a global variable only while it owns fewer than 500. This also applies to the tenant admin. The next make gets 409 with the code `too-many-global-variables`. The global variables of other owners do not count. Makes at the same time can give a few more, and the delete of another OpenCelium user can also give more (users-delete spec). These stay usable.

**A secret global variable.** Its value is a text with 1 character or more, but not `****`. Core keeps it in the secret storage of the tenant (decision 33). Each response shows `****`, and no application log line holds a value of a global variable. An address with `http` is permitted (assumption).

**The read.** It gives each field of the make, `key`, `owner` (username) and `access` (the access level of the sender), with the header `ETag`. Core makes the key. The list has the same fields, in name order (not case-sensitive), without pages. It leaves out a `value` larger than 1,024 bytes of JSON (assumption). `all=true` follows the connectors-access spec.

Core sends 1 list at a time to each OpenCelium user, also with `all=true`. Another list of the same user waits for the end of the first one. When the first one does not end in 5 seconds, the other list gets 503 with the code `list-busy`. When 4 lists of the user wait, the next one gets this response immediately.

**The change.** It follows decision 40 with the header `If-Match`. The body has 1 field of the make or more. With `value`, the body can also have `acceptAddresses`, and the response has the field `waiting` (connectors-variables spec). `null` gives the default of a field, but for `value` it is the new value. A change of a secret global variable without `addresses` keeps the stored addresses and does not examine them again. These changes must also give `value`:

1. A new address in `addresses`.
2. `secret` from `true` to `false`.

**A global variable in use.** A workflow uses a global variable when a node has a reference to it. A connector uses it when 1 of its values has a reference to it (connectors-variables spec). The workflows and the connectors of each owner count. Core refuses these requests with 409 and the code `global-variable-in-use`:

- the delete
- a change of `name` or `secret`
- a workflow limit without a workflow that uses the global variable
- each new workflow limit, when a connector uses the global variable.

Core examines `If-Match` before this check, but a delete does not use it.

The response names each such workflow and each such connector that the sender can read. `hidden` counts the others:

```json
{ "code": "global-variable-in-use", "workflows": [ { "key": "4d1e90", "name": "Sync tickets" } ], "connectors": [ { "key": "6f1c2a", "name": "Desk" } ], "hidden": 2 }
```

**The access.** The connectors-access spec gives the access levels, the rules of the access endpoints and the refused requests. With `execute`, an OpenCelium user can use the global variable in a workflow and in a value of a connector (connectors-variables spec). The delete of its owner moves it to the new owner (users-delete spec).

**The save of a workflow.** Core examines each reference `{#global...}`, with a case-sensitive name. The workflows spec gives the form of the errors and the check endpoint. A new or changed node has an error in these cases:

1. The global variable is unknown, or the sender has no `execute` on it. These 2 cases look the same.
2. The workflow limit does not contain the workflow. A make has no workflow key, so each workflow limit refuses it.
3. A secret global variable is not in `request.header` of a `request` node, or it is in an input of a script (workflows-scripts spec).
4. The address in the `url` of that node is not in `addresses`, or it holds a reference, or `url` is a script.
5. A reference with `rq` reads the `header` part of a node with a secret global variable. This is also an error for a node without a change.

Core gives errors 2 to 4 and warnings 2 and 3 only with `execute`.

Core keeps the workflow with a warning in these cases:

1. A node without a change has 1 of the errors 1 to 4. For error 1 and a sender who is not the owner, the workflows-access spec gives the exception.
2. A path without `?` at its end finds nothing.
3. A header `Authorization`, `Proxy-Authorization` or `Cookie` holds a global variable that is not secret.

**Other refused requests.** A field that breaks a rule gets 400, and the response names each such field (decision 23). An unknown workflow key, or a workflow without access, gets 404. A name in use gets 409, also without access to that global variable. The response names no owner. A body larger than 64 KB gets 413.

## Acceptance criteria

### The make, the read and the change

- **GLV-01** Given a name and a value, when an OpenCelium user sends the make, then the status code must be 201.
  1. The sender is the owner. Another OpenCelium user gets 404.
  2. A name in use in the tenant gets 409.
  3. A deleted sender gets 401.
  4. An owner of 500 global variables gets 409, and core keeps nothing. After a delete, the make gets 201.
- **GLV-02** Given a secret global variable, when an OpenCelium user reads it, then `value` must be `****`.
  1. No application log line holds the value.
  2. A new address without `value` gets 400, also from the owner.
  3. `secret` as `false` without `value` gets 400.
  4. A host of 253 characters is correct. A host of 254 characters gets 400, at the make and at the change.
- **GLV-03** Given a global variable, when its owner changes `value`, then a read must give the new value.
  1. The other fields stay the same.
  2. An old revision number gets 412, before 409. No `If-Match` gets 428.
  3. After a lock of the owner, a change, a delete and a share get 403. After the unlock, core accepts them.

- **GLV-10** Given a list in progress, when the same OpenCelium user asks for another list, then that list must get 503.
  1. The other list waits 5 seconds or less. When the first list ends before that, the other list gets 200.
  2. A list of another OpenCelium user gets 200 immediately.

### The use

- **GLV-04** Given a global variable in use, when its owner deletes it, then the status code must be 409.
  1. A change of `name` or `secret` also gets 409.
  2. A workflow limit without that workflow also gets 409.
  3. The response only counts the workflows without access.
- **GLV-05** Given a workflow with an unknown global variable, when its owner saves the workflow, then core must refuse it.
  1. A global variable without `execute` gives the same error.
  2. A node without a change gives a warning.
  3. An unknown path gives a warning.
- **GLV-06** Given a workflow limit, when another workflow gets a reference to the global variable, then core must refuse the save.
  1. A workflow of the limit can use it.
  2. After the delete of that workflow, no workflow can use it.
- **GLV-07** Given a secret global variable in a request body, when its owner saves the workflow, then core must refuse it.
  1. A header of a `request` node with an address of `addresses` is correct.
  2. Another address gives an error.
  3. An `rq` reference to that header gives an error.

### The access

- **GLV-08** Given an ACL entry `execute`, when its OpenCelium user saves a workflow with the reference, then core must keep it.
  1. A change, a delete and a share get 403.
  2. After `none`, a read gets 404.
  3. The list shows the access level.
- **GLV-09** Given a deleted owner, when the new owner reads the global variable, then the status code must be 200.
  1. The name, the value and the other ACL entries stay the same.

## Out of scope
- The value of a reference. A feature for all references gives it.
- The checks at the execution of a workflow, and a change of a value by a workflow.
- Scripts, a limit by category, and the history of the values.
- The global variables of an earlier OpenCelium version.
- The screens of the frontend.

## Decisions that apply
Decisions 3, 7, 9, 11, 13, 14, 15, 16, 18, 19, 20, 22, 23, 24 and 25. Decisions 30, 33, 36, 38, 40, 41, 43, 45, 46, 47, 48, 50, 55, 56 and 60.

The feature closes the access levels of a global variable in the open decision "ACL detailed design". It closes the place of the credential in "Credential safety of the raw request node". It answers open question 1 of the workflows spec.

New decisions are necessary for these questions. The architect agent drafts them:

1. The global variable as a resource with an ACL, its name in the tenant, and the term that replaces "Global Params".
2. The secret global variable: its secret, its addresses, and its places in a workflow.
3. The contracts between the global variables and the workflows, in the 2 directions.

## Open questions
1. Must a query value also accept a secret global variable? Assumption until the answer comes: no, because other systems can log the URL (assumption).
2. Must the address of such a node also accept a reference, for example `{#global.chatBaseUrl}`? Assumption until the answer comes: no, because a save cannot examine it (assumption).
