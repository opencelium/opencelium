# Workflow templates: the plan

## Approach
The workflow feature of `core` gets a new part for the workflow templates, with 1 collection. 1 operation makes the content from a workflow. It replaces each connector key with the name of its place, and asks the connector feature for the invoker names. The make keeps this content, and the direct download writes it into a template file without a write to the database. The upload gives the same content from a template file. Thus the 3 requests share the examination, the search for typed credentials and the size limit. The use puts the connector keys back and calls the make of a workflow. Thus each rule of a save applies. The engine, the job message and the worker do not know a workflow template. Thus the 2 deployment shapes behave equally.

## Modules and packages

| Package | Change |
|---|---|
| `core.workflow.template` (new) | The endpoints, the service, the repository, the stored type, the indexes, the template file and the move to a new owner |
| `core.workflow.rules` | The examination of a draft without its connectors, and the search for typed credentials |
| `core.workflow.store` | The read of a draft with View, without the calculation of its warnings. The make of a workflow for the use |
| `core.workflow.shared` | The stored form of a draft, the size of a JSON value, a body reader with the size limit as a parameter, and the limit of the workflow requests of 1 user for 1 more path |
| `core.connector.nodes` | The invoker names for a list of connector keys |
| `core.invoker.items` | The names for a list of invoker keys, with View |
| `core.config` | The file name rule of a download, from the invoker feature, without the numbers in a ZIP file |

A lower module is not possible: only `core` has a REST API and a database, and the engine uses no workflow template.

The new part uses `rules`, `shared` and the service of `store`. No other part of the workflow feature uses the new part. The feature declaration of the workflow feature stays, because each name that the new part uses is in it.

## Decisions

1. **The package of the workflow templates.** Options: (a) a part of the workflow feature, `core.workflow.template`. (b) a new feature `core.template`. Recommended: (a).
   - A workflow template holds a draft. It needs the rules of a draft, their error form, the stored form, the body reader and the limit of the requests. With (b), the workflow feature publishes these 5 internal parts, and each change of a rule is then a change of a published type.
   - The cost: the workflow feature becomes larger.

   Held by: build: the feature boundaries stop a use of the workflow rules by another feature.
2. **The examination without the connectors and the global variables.** Options: (a) the full examination of a save. It gets the answer "usable" for each connector, each item and each global variable. (b) a separate list of the rules without such data. Recommended: (a), because each new rule of a save then applies to a workflow template without a second change. With (b), a forgotten rule keeps incorrect content that each use refuses.
   The cost: the examination also calculates warnings that no response shows. The operation examines no access, so the use always goes through the make of a workflow (WFT-05).
   Held by: test WFT-07, with 1 incorrect draft for each group of rules: the upload and the check endpoint give the same errors.
3. **The stored form of the draft.** Options: (a) the stored form of a draft in a workflow document. (b) the draft as 1 JSON text in 1 field. Recommended: (a).
   - The 2 collections then have 1 form. A later change of this form is 1 migration.
   - With (b), a workflow template needs no second size check, because the database adds nothing to a text. But the workflow feature then has 2 stored forms of a draft.
   - The cost: a draft with long lists of small numbers can be too large for the database below the limit of the template file. The spec gives this case the status code 413.

   Held by: test WFT-06, with values that a database can change. Examples: a number with many digits, and a key with `$` or a dot.

## Interfaces and contracts

**The endpoints.** Each one needs a session JWT. A service names the access level of decision 41, and only the owner and the tenant admin have one.

| Endpoint | Purpose | Permission |
|---|---|---|
| `POST /api/workflow-templates` | The make | Rule "member", View on the workflow |
| `POST /api/workflow-templates/download` | The direct download | View on the workflow |
| `POST /api/workflow-templates/upload` | The upload | Rule "member" |
| `GET /api/workflow-templates` | The list | None more; `all=true` only for the tenant admin |
| `GET /api/workflow-templates/{key}` | The read | View |
| `GET /api/workflow-templates/{key}/file` | The download | View |
| `PATCH /api/workflow-templates/{key}` | The change | Edit, stored sender |
| `DELETE /api/workflow-templates/{key}` | The delete | Delete, stored sender |
| `POST /api/workflow-templates/delete` | The delete of more than 1 | Delete, stored sender |
| `POST /api/workflow-templates/{key}/workflows` | The use | Rule "member", View; then the rules of the make of a workflow |

**The error codes.** The spec names `unknown-template-format` and `possible-credential`. More codes of a full response: `invalid-workflow-template`, `workflow-template-not-found`, `workflow-template-name-in-use` and `invalid-delete-request`. The codes of the workflows spec stay for the body, the size, the revision number and the limit of the requests. The use gives the codes of the make of a workflow.

New codes in the list `errors`, each with its `path`:

- `unknown-place`: a node names no place of `connectors`, or the body of a use names an unknown place.
- `place-without-node`: a place has no node.
- `place-without-connector`: the body of a use gives no connector for a place.
- `invalid-place-name`: the name of a place is not an ID.
- `place-repeated`: the body of a make gives 1 name to 2 connectors.
- `unknown-connector`: the body of a make names a connector key that the workflow does not have.

A place with a connector that the sender cannot use gets the existing code `connector-not-usable`.

**The contracts, by responsibility:**

- **The invoker names of the places.** The connector feature publishes 1 more operation with the name `connector::workflows`. It takes the sender and the connector keys, and gives the invoker name of each connector. A connector without View, or with an invoker without View, is not in the answer. The answer does not tell the 2 cases apart. It asks the invoker feature through 1 more operation with the name `invoker::connectors`. The workflow feature does not use the invoker feature (decisions 44, 62).
- **The draft of a workflow.** The workflow store gives it as a value, in the form of the read, to a sender with View. The stored form of a draft is a value in the 2 stored documents (design guide rule 8). Only the 2 packages with a document use it, and no operation between 2 parts gives it.
- **The content of a workflow template.** 1 value holds the places and the draft with the names of the places. The make, the upload, the read, the 2 downloads and the use share it. Its text shows only the number of the places.
- **The search for typed credentials.** It takes a draft and gives the warnings. It has the limits of the other findings (workflows spec). Core calculates the warnings for each response and does not keep them. Thus a longer word list also applies to a stored workflow template.

**The stored document.** The collection `workflow_templates` has 1 tenant document for each workflow template (decisions 15, 16). It holds the owner, an empty list of ACL entries and the revision number (decisions 40, 41). It also holds the name, the description, the places with their invoker names, the parts of the draft and the names of the global variables. 1 unique index on the tenant, the owner and the name in lower case keeps the names unique. 1 index on the tenant and the ACL entries serves the condition of the list.

**The move to a new owner.** The new part implements the contract of the user feature, with the steps of the share (decision 60).

**The settings and the bootstrap properties.** None. The size limit is a constant, as for a workflow.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WFT-01, WFT-02 | Unit tests of the names of the places. 1 full-application test with 2 connectors of 1 invoker, a share with View, and an invoker without View |
| WFT-03 | Unit tests of the search, with a table of the places and the names. 1 full-application test of the 2 requests and the application log |
| WFT-04, WFT-05 | Unit tests of the place errors. 1 full-application test of the use, also with settings in the first workflow |
| WFT-06 | Unit tests of the template file. 1 full-application test with 2 OpenCelium users, the 2 downloads and the upload |
| WFT-07 | Unit tests of the errors of a template file. 1 full-application test: the collection stays empty |
| WFT-08, WFT-09 | Slice tests of the headers and the 2 delete bodies. 1 full-application test of the change, the 2 deletes, the list, the tenant admin and the move |

More tests:

- **The names:** a sender gives the name `connector_1` to the second connector. The first connector then gets `connector_2`.
- **The order of the refusals:** a direct download with an error of the content and a typed credential gives only the errors. A use with an incorrect place and an incorrect draft gives only the place errors.
- **The size:** the largest workflow makes a workflow template. A use that gives a larger workflow gets 413. The limits apply without a `Content-Length` header.
- **The file name:** a name with `/`, `"` and characters outside ASCII gives a correct header.
- **The tenants:** a template key of another tenant is an unknown template key in each endpoint.
- **The requests of 1 user:** an open read of a workflow template lets a read of a workflow wait. The 2 deletes do not wait.
- **The deleted and the locked sender:** each write refuses them.
- **The global variables:** a workflow template with a global variable does not stop its delete.
- **The logs:** no log line at the level DEBUG has a value of a node, for each endpoint.
- **The delete of more than 1:** the access to 1 workflow template goes away between the examination and the delete. The others go away, and the response is 204.

The tests use the requests and the stored workflows of `testsupport`.

## Risks

| Risk | How the plan handles it |
|---|---|
| A connector key stays in the content and goes out with the template file. | Core replaces the key in each node of the type `operation`, the only type with a connector. A test searches the full response and the full file for each key, with a `layout` without a key. |
| An error or a log line shows a typed credential. | The errors and the warnings hold only the alias, the path and a fixed message. The endpoints take the body as a stream and give the file as a stream, as the workflow and invoker endpoints do. |
| The access to a connector changes between the check of the places and the make of the workflow. | The make examines the access again. The error then names the node and not the place. |
| The largest template file needs many times this memory as objects. | 1 request at a time for each OpenCelium user, together with the workflow requests. |
| A sender keeps a workflow template with a draft above the limit of a workflow. | Accepted: only an upload can bring it, and each use gives 413. |
| A move with a numbered name makes the template file some bytes larger than the limit. | Accepted: the upload of this file gives 413, and the owner can select a shorter name. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Architecture section 3.4 has a row for the workflow templates. The rows of the invoker storage, the connector storage and the workflow storage name the new operations. The row of the multipart configuration names the file name rule. Decision 44 points to the invoker names of the places.
