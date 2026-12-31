# Workflows access

## User story
As an OpenCelium user, I want to share my workflows with other OpenCelium users of my tenant, so that a team can read, change and run 1 workflow together.

## Context
Without a share, only the owner and the tenant admin have access to a workflow. A team must use 1 workflow together, the same as 1 invoker or 1 connector. But a run uses the connectors of the owner, so a change by another OpenCelium user must not send their data to a new address. Sections 3.4, 6.3 and 6.7 of the architecture document apply.

## Scope
Each endpoint uses only the workflows of the current tenant (decision 15). A session JWT is sufficient for each endpoint of this feature, without an RBAC role, except the list with `all=true`.

**The access levels.** An OpenCelium user has 1 access level for each workflow. Each access level contains the access level above it in the table:

| Access level | What the OpenCelium user can do |
|---|---|
| `view` | Read the workflow in the list and through `GET /api/workflows/{key}`. Use the workflow key in a workflow limit (global-variables spec). Make a workflow template from the workflow, or download its template file directly (workflows-templates spec). |
| `execute` | Start a run of the workflow (execution spec). |
| `edit` | Use `PUT` and `PATCH`, and the check endpoint with the workflow key. |
| `delete` | Use `DELETE`. |
| `admin` | Use the 2 access endpoints of this spec. |

The connectors-access spec gives the rules for the access level of an OpenCelium user, for the ACL entries and for the tenant admin. A change of a workflow keeps the owner and the ACL entries.

**The access endpoints.** A workflow has the 2 access endpoints of the invokers-access spec, with their rules, their application log line and their response. The workflow key is in place of the invoker key. The access levels are the levels of the table above:

```http
PUT /api/workflows/4d1e90/access   {"user": "ben@acme.com", "level": "edit"}
PUT /api/workflows/4d1e90/access   {"user": "ben@acme.com", "level": "none"}
PUT /api/workflows/4d1e90/access   {"everyone": true, "level": "view"}
GET /api/workflows/4d1e90/access
```

**The content.** A share shows each value of each node, with the key of its connector and the names of its global variables. It also shows the settings of the workflow and its applied settings (workflows-settings spec). It gives no access level on a connector or on a global variable. Thus a secret must be in a connector or in a secret global variable, not in a node.

**A run.** A run uses the access levels of the owner on the connectors and the global variables (execution spec). Thus an OpenCelium user with `execute` on the workflow can start a run without an access level on its connectors.

**A change by another OpenCelium user.** This rule applies to each sender who is not the owner. It applies to a change of `order`, and to a new, changed or removed node. A node has a change as in the workflows spec.

- The sender must have `execute` on the connector of each node of the changed workflow, also of each node without a change.
- The sender must have `execute` on each global variable that a node names.

If not, core refuses the change with 400. The response has error 6 of the workflows spec or error 1 of the global-variables spec for each such node. The check endpoint gives the same errors. Without this rule, a new node can send the data of a connector to an address of the sender.

A change of only `name`, `description`, `settings`, `layout` or the `name` of a node does not need this. Core then gives the warnings of the workflows spec.

For each change, each delete and each share, core reads the sender from the database. A deleted sender gets 401, also a deleted owner. A locked sender gets 403, also the owner. For a change and a delete, a sender with the role `ADMIN` only in the session JWT also gets 403, except the owner. A lock must apply at once, because a schedule can run the changed workflow again and again. No run of a workflow starts while its owner is locked (workflows-run-start spec). But without this rule, a run can use a change by a locked owner after an unlock, or after a move to a new owner.

**The workflow name.** For a change by another OpenCelium user, the workflow names of the owner count. Thus the status code 409 can show that the owner has a workflow with that name, also when the sender cannot read it.

**The read and the list.** The read form and each list entry have the access level of the sender in `access`. `PUT` and the make ignore `access`. `GET /api/workflows` gives the workflows of the OpenCelium user. It also gives each workflow with an ACL entry for that OpenCelium user or for all OpenCelium users. `all=true` gives the tenant admin each workflow of the tenant.

**A refused request.** These rules apply to each endpoint of the workflows:

1. Without access, the status code is 404, the same as for an unknown workflow key.
2. With an access level that is too low, the status code is 403 (decision 23).
3. Core examines the access before the header `If-Match`. Thus 404 and 403 come before 400, 409, 412 and 428. The check endpoint is the exception: an error in the form of its body comes first.
4. Core examines the access level again in the write of a change and of a delete. Thus a workflow whose access level drops during the request stays as it is.

**The global variables.** The response for a global variable in use (global-variables spec) names each workflow on which the sender has `view`. It counts the others.

## Acceptance criteria

### The share

- **WFA-01** Given an ACL entry `view`, when its OpenCelium user reads the workflow, then the status code must be 200.
  1. `access` is `view`.
  2. A change, a delete and a share get 403, also with an old revision number.
  3. The check endpoint with the workflow key gets 403.
- **WFA-02** Given an ACL entry, when an OpenCelium user with `admin` sets `none`, then core must remove the ACL entry.
  1. Its OpenCelium user then gets 404.
  2. 1 application log line shows each change, with usernames only.
  3. The owner, an unknown OpenCelium user and `everyone` with `admin` get 400.
- **WFA-03** Given an ACL entry `edit`, when its OpenCelium user changes the workflow name, then the status code must be 200.
  1. The owner and the ACL entries stay the same.
  2. A workflow name of the owner in use gets 409.
  3. A delete and a share get 403.
  4. After a lock of the OpenCelium user, its change gets 403, and the workflow stays the same. This also applies to a change and a share by the owner.
- **WFA-04** Given an ACL entry `delete`, when its OpenCelium user deletes the workflow, then the status code must be 204.
  1. A read by the owner then gets 404.
  2. A share gets 403.
  3. After a lock of the OpenCelium user, its delete gets 403, and the workflow stays. This also applies to a delete by the owner.

### The change by another OpenCelium user

- **WFA-05** Given `edit` and a connector without `execute`, when the OpenCelium user changes another node, then core must refuse the change.
  1. The response names each node with that connector.
  2. A global variable without `execute` gives the same result.
  3. A change of only `layout` gets 200.
- **WFA-06** Given `edit` and `execute` on each connector, when the OpenCelium user adds a node, then core must keep it.
  1. The owner reads the new node.

### The list

- **WFA-07** Given an ACL entry, when its OpenCelium user lists the workflows, then the list must show the workflow.
  1. The list entry has the access level in `access`.
  2. An ACL entry for all OpenCelium users gives the same result.
  3. For 2 ACL entries, the higher access level applies.

### A refused request

- **WFA-08** Given no access to a workflow, when a request names it, then the status code must be 404.
  1. The response is the same as for an unknown workflow key.
  2. This also applies to the access endpoints and the check endpoint.
  3. A change without `If-Match` also gets 404.

### The global variables

- **WFA-09** Given `view` on a workflow, when its OpenCelium user adds it to a workflow limit, then core must accept it.
  1. The response for a global variable in use names the workflow.
  2. Without access, the status code is 404.

## Out of scope
- An ACL entry for a group.
- A change of the owner of a workflow by its owner.
- A list or a search of the OpenCelium users.
- A message to an OpenCelium user who gets or loses access.
- The run of a workflow, its history and its logs, also after a move to a new owner.
- A share of the connectors and the global variables of a workflow in the same request.
- 2 OpenCelium users in the editor of 1 workflow at the same time. The revision number refuses the second change.
- The role of the tenant admin in the cloud mode. The Service Portal gives it.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 15, 18, 19, 22, 23, 40, 41, 43, 48, 55, 56, 60, 62, 63, 64, 65 and 67.

The feature closes a part of the open decision "ACL detailed design": the access levels of a workflow and their meaning.

A new decision is necessary for these questions. The architect agent drafts it:

1. The access levels of a workflow, and the workflow name in a response with 409. This changes a clause of decisions 41 and 65.
2. The change by another OpenCelium user. This changes the clauses of decisions 62 and 65 on a node without a change.
3. The OpenCelium user whose access levels a run uses.

## Open questions
None.
