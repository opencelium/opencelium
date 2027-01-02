# Workflow templates

## User story
As an OpenCelium user, I want to make a workflow template from a workflow, so that I can build similar workflows quickly, also in another installation.

## Context
A workflow names its connectors by key. These keys have no meaning for another OpenCelium user or in another installation, so a copied workflow does not work there. Sections 3.4, 6.1, 6.3 and 6.7 of the architecture document apply.

## Scope
A **workflow template** holds the draft of a workflow without its connectors. The **template key** is a text that core makes. It is unique in the tenant, does not change and gives no access. Each endpoint uses only the workflow templates of the current tenant (decision 15). A session JWT is sufficient. But the make, the upload and the use need the role `MEMBER` or `ADMIN` (decision 55).

```http
POST   /api/workflow-templates                    the make from a workflow
POST   /api/workflow-templates/download           the direct download from a workflow
POST   /api/workflow-templates/upload             the upload of a template file
GET    /api/workflow-templates                    the list
GET    /api/workflow-templates/{key}              the read
GET    /api/workflow-templates/{key}/file         the download of the template file
PATCH  /api/workflow-templates/{key}              the change of the name and the description
DELETE /api/workflow-templates/{key}              the delete
POST   /api/workflow-templates/delete             the delete of more than 1 workflow template
POST   /api/workflow-templates/{key}/workflows    the use
```

**The connector places.** A **connector place** is a name in the workflow template that stands for 1 connector. 2 places can have the same invoker.

**The make.** The body names the workflow:

```json
{
  "name": "Tickets to CMDB",
  "description": "Makes a CI for each open ticket.",
  "workflow": "4d1e90",
  "connectors": { "6f1c2a": "ticketSystem" }
}
```

- `name` and `description` follow the rules of the connectors spec. The name is unique for each owner, not case-sensitive.
- `workflow` is a workflow key. The access level `view` is sufficient, because its OpenCelium user can already read each value of each node.
- `connectors` is optional. It gives the name of the place for a connector key of the workflow. A name is an ID of the invoker-format spec and occurs 1 time.
- Each other connector gets the name `connector_1`, `connector_2` and so on, in the sequence of the nodes in `order`. Core uses the lowest available number.
- The workflow template gets the stored `draft`, with `layout`. In each node, the name of the place replaces the connector key.
- Each make gives a new workflow template, also for the same workflow. The sender is its owner.

**The settings.** The workflow template holds no settings of the workflow, for example the longest run time or the time zone. They depend on the company and its machines, so another company needs others. A new workflow from the workflow template has no choice, so the defaults apply (workflows-settings spec).

The workflow template holds no workflow key, no connector key, no connector name and no value of a connector. It also holds no schedule, no webhook and no ACL entry of the workflow.

**The invoker of a place.** A place has the invoker name of its connector in `invoker`. It is `null` if the sender has no `view` on the connector or on its invoker. A template file gives an invoker name with the rules of the invoker-format spec, or `null`.

**The read.** It gives this form, with the header `ETag`:

```json
{
  "key": "a81f3c",
  "name": "Tickets to CMDB",
  "description": "Makes a CI for each open ticket.",
  "owner": "anna@acme.com",
  "access": "admin",
  "connectors": {
    "ticketSystem": { "invoker": "Jira" },
    "connector_1": { "invoker": null }
  },
  "globalVariables": ["defaultTeam"],
  "draft": { "nodes": {}, "order": [], "layout": {} },
  "warnings": []
}
```

- `access` has the access level of the sender (workflows-templates-access spec).
- `globalVariables` has the names of the global variables in the references of the nodes. The use needs them. But a workflow template is no use of a global variable, so it does not stop a delete or a new name.
- The make and the upload get 201 with this form. The change gets 200 with it.
- The list has `key`, `name`, `description`, `owner`, `access` and `connectors` of each entry, without pages. The order and `all=true` follow the connector list (connectors spec, connectors-access spec).

**The template file.** The download gives the file `<name>.json`, with the file name rule of the invokers spec. It has `format`, `name`, `description`, `connectors` and `draft` in the form of the read. `format` is the number `1`. A later form of the file gets another number.

**The direct download.** It gives the template file of a workflow, and core keeps no workflow template. It takes the body of the make and follows its rules. But a name in use is not an error, and no role is necessary. The reason: it makes no resource, and the read of the workflow shows the same values.

A template file has no place for a warning. Thus a direct download with a `possible-credential` warning gets 400 with the code `possible-credential` and the `warnings`. With `"acceptWarnings": true` in the body, core gives the template file. The errors of the content come first.

**The upload.** It takes 1 template file as the JSON body. `format`, `name`, `connectors` and `draft` are necessary. A template file with another `format`, or without it, gets 400 with the code `unknown-template-format`. The exception is a template file of an earlier OpenCelium version (workflows-templates-legacy-format spec).

**The errors of the content.** The make, the direct download and the upload examine `draft` with the rules for a save of a workflow. They refuse incorrect content, also from a stored workflow that breaks a later rule. Core does not examine a rule that needs a connector or a global variable. These can be different at each use, so only the use examines them. These cases are also errors:

1. A `connector` of a node is not a place of `connectors`.
2. A place has no node.

A refused request gets 400 with the error form of the workflows spec, and core keeps nothing.

**The warning for a typed credential.** A workflow template goes to other persons, so a typed credential must not go with it. Core cannot know if a text is a credential. Thus core gives the warning `possible-credential` and keeps the workflow template. Only the direct download has another rule. The warning applies to a header, a query parameter, a field of a body and an input of a script. It also applies to each field in their values, and to the query of `url`. These are the conditions:

1. Its name contains 1 of these words: `password`, `passwd`, `pwd`, `passphrase`, `secret`, `token`, `credential`, `apikey`, `accesskey`, `privatekey`, `subscriptionkey`, `authorization`. Upper case, `-`, `_`, `.` and spaces do not count.
2. Its value is typed, or it is an object or a list that holds a typed value at any depth. A typed value is a number, or a text with 1 character or more. The text has no reference and no placeholder.

A typed value counts only for the nearest name above it that agrees with condition 1, for example only for `password` in `{"credentials": {"password": "abc"}}`. An expression and a script are no typed values. A value in an input of a script counts only for a name in the inputs of that script. In such an input, a placeholder is only text (workflows-scripts spec).

The make, the upload, the change and the read give the warnings, each with the `alias` and the `path` of the field. They also give the warnings for the open places (workflows-templates-legacy-repair spec). They give no other warning, because the use gives the warnings of a save.

**The use.** The body gives the new workflow its name and its connectors:

```json
{ "name": "Tickets Berlin", "connectors": { "ticketSystem": "9b3e07", "connector_1": "8b20d4" } }
```

- Core makes a new workflow from the content of the workflow template. The sender is its owner.
- `description` is optional. Without it, the workflow gets the description of the workflow template.
- Each place must have 1 connector key. A missing or unknown place is an error with its `path`, for example `/connectors/ticketSystem`.
- An unknown connector and a connector without `execute` give the same error, 1 time for each place. 2 places can have the same connector.
- The errors of `connectors` come alone. Core examines the content of the workflow template only when each place has a connector that the sender can use.
- Each rule for the make of a workflow applies, also its errors, its warnings and its response.

**The change.** `PATCH` takes `name`, `description` or the 2, and follows decision 40 with the header `If-Match`. `null` removes the description. A body without a field also gives the next revision number. The content does not change, because a new make from the changed workflow is sufficient.

**The delete of more than 1.** The body has 1 to 100 template keys, for example `{"keys": ["a81f3c", "b2e907"]}`, and another number gets 400. A template key that occurs 2 times counts 1 time. An unknown template key, or one without access, gives 404. A template key with an access level that is too low gives 403. The response then names these template keys, and core deletes nothing. If not, the response is 204. A workflow template that another request deletes at the same time is not an error.

**The access.** The owner and the tenant admin have the access level `admin` on a workflow template (decision 41). Another OpenCelium user gets an access level only through a share (workflows-templates-access spec). A change and a delete read the sender from the database (workflows-access spec). Without access, the status code is 404, the same as for an unknown template key. A delete gets 204 and examines no `If-Match`. When an admin deletes the owner, the workflow template moves to the new owner, with the name rule of the users-delete spec.

**Other refused requests.**

- An unknown field in a body gets 400.
- A name in use gets 409. Core adds no number to that name.
- A make or a change with a body larger than 5 MB gets 413. For the delete of more than 1, the limit is 256 KB.
- A workflow template with a template file larger than 10 MB, or too large for the database, gets 413. A use that gives a workflow above the size limit of a workflow also gets 413 (workflows spec).
- The requests of the workflow templates count as workflow requests of 1 user (workflows spec). The 2 deletes are the exception.

**Accepted risks.**

- The warning examines only names. A credential in a field with another name, in a path, in an expression or in the code of a script gives no warning. A name inside a text, for example `"password=abc"`, also gives none.
- Core does not examine `layout`. A connector key or a credential that the frontend puts there goes into the workflow template without a warning.
- A sender can ignore the warning. The credential is then in the template file.
- A node of a workflow template from another person can send the data of a connector to an address of that person. The use starts no run, so the sender can examine the nodes first.
- The runs of a new workflow can be parallel, also when the first workflow had another choice.
- A global variable with a workflow limit refuses each use, the same as each make of a workflow.

## Acceptance criteria

### The make

- **WFT-01** Given a workflow, when its owner makes a workflow template from it, then the status code must be 201.
  1. The response holds no connector key.
  2. The workflow stays the same.
  3. A name in use gets 409.
  4. A make with another name gives another one.
- **WFT-02** Given `view` on a workflow, when its OpenCelium user makes a workflow template, then the sender must own it.
  1. `invoker` is `null` without `view` on the connector.
  2. Without access to the workflow, or with an unknown workflow key, it gets 404.
  3. Without a role, it gets 403.
- **WFT-03** Given a typed value in the header `X-Api-Key`, when core makes the workflow template, then a warning must name it.
  1. A typed script input gives one. A reference gives none.
  2. No message and no application log line has the value.
  3. A direct download gets 400 without `acceptWarnings`.

### The use

- **WFT-04** Given a connector for each place, when the owner uses the workflow template, then core must make a new workflow.
  1. Each node has the connector of its place.
  2. A workflow name in use gets 409.
  3. The workflow has no choice in `settings`.
- **WFT-05** Given a place without a connector, when the owner uses the workflow template, then core must refuse it.
  1. The error names the place.
  2. A connector without `execute` gives an error.
  3. With all places filled, an unknown global variable gives an error.
  4. Core keeps no workflow.

### The template file

- **WFT-06** Given a downloaded template file, when another OpenCelium user uploads it, then the status code must be 201.
  1. The connector places and the draft are the same.
  2. The sender is the owner.
  3. A direct download gives an equal template file, and the list stays the same.
- **WFT-07** Given a template file with 2 errors, when a sender uploads it, then the response must name the 2 errors.
  1. The status code is 400, and core keeps nothing.
  2. An unknown `format` gets 400.
  3. A name in use gets 409.

### The change, the delete and the access

- **WFT-08** Given a workflow template, when its owner changes the name, then the status code must be 200.
  1. An old revision number gets 412. No `If-Match` gets 428.
  2. A change of `draft` gets 400.
  3. A delete of 1 or of 2 gets 204, and each workflow stays.
- **WFT-09** Given no access to a workflow template, when an OpenCelium user names it, then the status code must be 404.
  1. The list does not show it.
  2. The tenant admin has access.
  3. After a move, the new owner has access.
  4. A delete that names it deletes nothing.

## Out of scope
- The share of a workflow template with other OpenCelium users (workflows-templates-access spec).
- The upload of a template file of an earlier OpenCelium version (workflows-templates-legacy-format spec).
- A change of the content of a workflow template, and an update of the workflows from it.
- The workflow templates that OpenCelium supplies, for example from the Service Portal.
- The invokers and the values of the global variables in the template file.
- The screens of the frontend.

## Decisions that apply
For the resource and its access, decisions 7, 15, 18, 19, 22, 23, 40, 41, 43, 55, 56, 60, 67, 70 and 85.

For the content, decisions 13, 44, 48, 50, 61, 62, 63, 64, 65, 68 and 80.

## Open questions
None.
