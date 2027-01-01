# Workflow templates: the share

## User story
As an OpenCelium user, I want to share my workflow templates with other OpenCelium users of my tenant, so that a team can build workflows from them.

## Context
The workflows-templates spec gives access to a workflow template only to its owner and the tenant admin. Without a share, a team must send the template file from person to person. This feature adds the share. Sections 3.4, 6.3 and 6.7 of the architecture document apply.

## Scope
Each endpoint uses only the workflow templates of the current tenant (decision 15). A session JWT is sufficient for the 2 access endpoints, without an RBAC role.

**The access levels.** An OpenCelium user has 1 access level for each workflow template. Each access level contains the access level above it in the table:

| Access level | What the OpenCelium user can do |
|---|---|
| `view` | Read the workflow template, also in the list. Download its template file. Use it to make a workflow. |
| `edit` | Change the name and the description. |
| `delete` | Use the 2 delete endpoints. |
| `admin` | Use the 2 access endpoints of this spec. |

A workflow template has no access level `execute`, because it does not run. `view` is sufficient for the use, because a downloaded template file gives the same content to an upload. The invokers-access spec gives the rules for the access level of an OpenCelium user, for the ACL entries and for the tenant admin. When an admin deletes an OpenCelium user, the rules of the users-delete spec apply to the ACL entries.

**The access endpoints.** A workflow template has the 2 access endpoints of the invokers-access spec, with their rules, their application log line and their response. The template key is in place of the invoker key:

```http
PUT /api/workflow-templates/a81f3c/access   {"user": "ben@acme.com", "level": "view"}
PUT /api/workflow-templates/a81f3c/access   {"user": "ben@acme.com", "level": "none"}
PUT /api/workflow-templates/a81f3c/access   {"everyone": true, "level": "view"}
GET /api/workflow-templates/a81f3c/access
```

**The use.** The rules of the workflows-templates spec apply to each sender. Thus the sender needs the role `MEMBER` or `ADMIN`, and `execute` on the connector of each place. The sender owns the new workflow. A share gives no access level on a connector, on an invoker or on a global variable.

**The read and the list.** The read form and each list entry have the access level of the sender in `access`. The list also gives each workflow template with an ACL entry for the sender or for all OpenCelium users.

**The warning for a typed credential.** A share accepts a workflow template with the warning `possible-credential`, without a confirmation. The reason: the read shows the warning to each OpenCelium user with access, and a share of a workflow has no such confirmation.

**A refused request.** These rules apply to each endpoint of the workflow templates:

1. Without access, the status code is 404, the same as for an unknown template key.
2. With an access level that is too low, the status code is 403 (decision 23).
3. Core examines the access before the header `If-Match`. Thus 404 and 403 come before 412 and 428.
4. A delete of more than 1 examines the access for each template key first. 404 comes before 403, and the response names these template keys. Core deletes nothing.
5. Core examines the access level again in the write of a change and of a delete. Thus a workflow template whose access level drops during the request stays as it is. A delete of more than 1 still deletes the other workflow templates and gets 204.

**Accepted risks.**

- An OpenCelium user with `view` sees each typed value of the nodes, also a typed credential. The OpenCelium user also sees the invoker names and the names of the global variables.
- An OpenCelium user with `view` can keep the template file. The removal of the ACL entry does not remove that file.
- The download of the template file shows no warning for a typed credential, because the file has no place for it.
- For a change by another OpenCelium user, the names of the owner count. Thus 409 can show that the owner has a workflow template with that name.

## Acceptance criteria

- **WTA-01** Given an ACL entry `view`, when its OpenCelium user uses the workflow template, then core must make a new workflow.
  1. The sender owns it.
  2. The read and the list have `view` in `access`.
  3. A change, each delete and a share get 403.
- **WTA-02** Given an ACL entry `edit`, when its OpenCelium user changes the name, then the status code must be 200.
  1. The owner and the ACL entries stay the same.
  2. A name of the owner in use gets 409.
  3. A delete gets 403. With `delete`, it gets 204.
- **WTA-03** Given an ACL entry, when an `admin` sets `none`, then its OpenCelium user must get 404.
  1. 1 application log line shows the change, with usernames only.
  2. The level `execute`, and `everyone` with `admin`, get 400.

## Out of scope
- An ACL entry for a group.
- A change of the owner of a workflow template by its owner.
- A change of the content of a workflow template.
- A share of the connectors and the global variables that a use needs.
- A list or a search of the OpenCelium users.
- A message to an OpenCelium user who gets or loses access.
- The role of the tenant admin in the cloud mode. The Service Portal gives it.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 15, 18, 19, 22, 23, 40, 41, 43, 55, 56, 60, 67, 70 and 85.

The feature closes no open decision.

## Open questions
None.
