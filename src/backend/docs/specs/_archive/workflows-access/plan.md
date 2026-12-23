# Workflows access: the plan

## Approach
The workflow feature becomes the fourth user of the share. It gets the 2 access endpoints, and the share does the rules of the ACL entries. Each operation on a workflow names the access level of the spec, in the read and in the conditional write. 1 rule is new: the change by another OpenCelium user. The examination of a workflow gets the stored order and the fact that the sender is not the owner. It then gives an error where the owner gets a warning. The 2 contracts of `variables::in-use` stay as they are, and their implementation asks for `view` (decision 65). The feature is only in core, so the 2 deployment shapes have the same behaviour. The engine gets no part.

## Modules and packages

| Package | Content |
|---|---|
| `core.workflow.access` | The 2 access endpoints, a new part of the feature |
| `core.workflow.store` | The access level of each operation, the contract of the share, the access level in the read and in the list, and the index of the ACL entries |
| `core.workflow.rules` | The rule for a change by another OpenCelium user |
| `core.workflow.shared` | The field `access` in the read form and in the OpenAPI description of the body |
| `core.workflow.edit`, `core.workflow.check` | The description of the status code 403 |
| `core.authz` | The check of the stored sender at a change (decision 4 of this plan) |

No part goes into a lower module, because each part is an endpoint, a stored form or a rule of a save.

The feature declaration of `core.workflow` gets `core.share`.

## Decisions

1. **A connector that the owner cannot use.** Another OpenCelium user can add a node with a connector on which only the sender has `execute`. What does a save do? This is open question 1 of the spec. Options:
   - (a) Nothing. The run does not start.
   - (b) A warning in the response to the sender.
   - (c) An error.

   Recommended: (a). Options (b) and (c) show the sender on which connectors the owner has no access level. They also need a new rule for the roles of the owner, because the access control knows only the roles of the sender. The access levels can change after the save, so the run must examine them in each case (decision 62). With (a), the owner sees the problem as a warning at the next read, and the sender sees it only at the run. Candidate for section 7 of the architecture document, in record 70.

2. **The place of the rule for another OpenCelium user.** Options:
   - (a) In the examination: the rule gives an error at a node without a change.
   - (b) After the examination: the service refuses a change that has a warning for a connector or a global variable.

   Recommended: (a). A result has 100 warnings or less. With (b), a sender adds 100 empty LOOP nodes, and their warnings leave no space for the warning on the connector. Core then keeps the change. With (a), a full list of errors also refuses the change.

3. **The index for the list.** The list also finds the workflows of the ACL entries. Options:
   - (a) An index on the tenant ID, the kind of the subject and the user ID of an ACL entry.
   - (b) The index of the connectors, without the kind.
   - (c) No index.

   Recommended: (a). The search for an ACL entry for all OpenCelium users has no user ID. With (b) and (c), MongoDB thus reads each workflow of the tenant, and 1 workflow can have 16 MB. In a test with 2,000 workflows and 14 results, MongoDB read 28 documents with (a) and 2,000 with (b) and (c).

4. **A deleted sender and a removed tenant admin.** A session JWT and its roles stay valid until it expires. A node of a change stays after that, and each run uses it with the access levels of the owner. Options:
   - (a) Core accepts the change, the same as for an invoker or a connector (decision 67).
   - (b) A change by another OpenCelium user needs the stored sender.
   - (c) Each operation on a workflow needs the stored sender, also a read and a delete.

   Recommended: (b). A lasting effect is the reason for the stored sender in decisions 66 and 67, and it applies here. It costs 1 database read at each check of the access, only for a sender who is not the owner. With (b), a removed tenant admin can still delete a workflow, as each other resource. Option (c) stops this for a workflow only. Candidate for section 7, in record 70.

## Interfaces and contracts

**The new endpoints.** The share gives their body, their response, their errors and their log line (decision 41).

| Method and path | Purpose | Permission |
|---|---|---|
| `GET /api/workflows/{key}/access` | The owner and the ACL entries | `admin` on the workflow, with the stored sender (decision 67) |
| `PUT /api/workflows/{key}/access` | The set or the removal of 1 ACL entry | The same |

**The access levels of the other endpoints** are in the spec. The read and the conditional write of 1 request ask for the same access level.

**The order of the checks.** The access comes before the header `If-Match` and before the body (WFA-08). The check endpoint is the 1 exception, because the workflow key is in its body: the errors on the form of the body come first. They show nothing about a workflow.

**The status code 403.** The access-denied handler writes it (decision 23). The OpenAPI document gets it for the change, the delete and the check (decision 43).

**The field `access`.** It is in the read form and in each list entry, in lower case, the same as for a connector. A make gives `admin`. The make, `PUT` and the check ignore the field in a body.

**The examination of a workflow** gets 2 more inputs:

- the stored order
- if the sender is the owner.

The rule of the spec applies when the sender is not the owner, and the order or a node has a change. A removed alias is also a change. The order uses the same comparison of JSON values as the nodes. An empty `else` and a missing `else` are thus different, which is the safe side. The rule changes only 2 results: the connector and the global variable that the sender cannot use. Each other warning at a node without a change stays a warning.

**The tenant admin** is another OpenCelium user too, but has `admin` on each connector and each global variable. Thus only an unknown connector or an unknown global variable refuses its change.

**The stored sender at a change.** The access control gets 1 more operation for decision 4 of this plan. A deleted sender gets 401. A tenant admin of the session JWT that the stored sender does not confirm gets 403, also with an ACL entry. The owner only must not be deleted. Core asks at the first check and again directly before the write (decision 67). The check endpoint keeps nothing, so it does not ask. No other feature gets a new contract for this.

**The conditional write of a change** has 1 more condition: the owner of the examination. Without a match, the sender gets 412 when the access level is still sufficient (decision 70).

**The size of a document.** The size check of a draft keeps 1 MB free for the other fields. This is space for approximately 10,000 ACL entries, so a share stays below the limit of the database.

**The settings.** The feature adds no runtime setting, no bootstrap property and no dependency.

## Test strategy
The tests use the workflow fixture, the workflow requests, the user requests, the stored workflows, the stored connectors and the stored global variables of `testsupport`. Its step before the body changes the data during a request.

| Criterion | Test |
|---|---|
| WFA-01 | Full application: each endpoint with each access level, as 1 matrix. A change with an old revision number and without `If-Match`. |
| WFA-02 | Slice: the 2 endpoints. Full application: the share, the removal, the refused ACL entries, the log line. The stored-sender test of the other features also gets the workflow. |
| WFA-03 | Full application: the change with `edit`, and a workflow name of the owner in use. |
| WFA-04 | Full application: the delete with `delete`. |
| WFA-05 | Unit: the examination for the owner and for another OpenCelium user, with each kind of change: a new, a changed, a removed and a renamed node, the order, and only the layout or a name. Also a workflow with 100 other warnings. Full application: `PUT`, `PATCH` and the check endpoint. |
| WFA-06 | Full application: a new node of another OpenCelium user, and the read by the owner. |
| WFA-07 | Full application: the list with an ACL entry for 1 and for all OpenCelium users, with the 2, and with `all=true`. MongoDB uses the index. |
| WFA-08 | Full application: each endpoint without access and with an unknown workflow key, as 1 matrix. |
| WFA-09 | Full application: a workflow limit with `view` and without access, and the response for a global variable in use. |

3 tests change the data between the first check and the write: a lower access level, a removed ACL entry, and a new owner. For decision 4 of this plan, a deleted, a locked and a removed tenant admin send `PUT` and `PATCH`, also with an ACL entry `edit`. A deleted sender without the role `ADMIN` does the same, with an ACL entry for all OpenCelium users. In 1 more test, the role goes during the request.

## Risks

| Risk | How the plan handles it |
|---|---|
| Another OpenCelium user adds a node that sends the data of a connector to its own address. | The rule of the spec applies in the examination of each save (decision 2 of this plan). |
| The workflow gets a new owner between the examination and the write. The move keeps the revision number (decision 60). | The conditional write also examines the owner. The change then gets 412. |
| The access level drops during a request. | The conditional write has the necessary access level (decision 40). A new read of the access then gives 403 or 404. |
| The sender loses `execute` on a connector at the same time as the save, or after it. The node stays, and a run uses the access level of the owner. | Accepted in decision 70. The check at a run does not find this case, because it examines the owner. But the sender had `execute` at the save, and the owner can remove the node. |
| A removed or deleted tenant admin reads or deletes a workflow until the session JWT expires. | Accepted in decisions 56, 60 and 67 for each resource with an ACL. A change and a share need the stored sender. A locked sender without the role `ADMIN` keeps its ACL entries (decision 56). |
| A workflow has a node with a deleted connector. Then another OpenCelium user cannot change the nodes. | The response names each such node, and the sender can repair it in the same request. The owner can still save. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the record 70. It answers the 3 questions of the spec and holds the decisions 1 and 4 of this plan.
- The open decision "ACL detailed design" does not name the access levels of a workflow. The notes at the end of the related records point to record 70.
- Section 3.4 gives the access levels, the access endpoints and the rule for another OpenCelium user in the workflow storage. Its access control names the stored sender at a change. Section 6.7 says whose access levels a run uses.
- The workflows spec and the global-variables spec point to this spec for the access and for a node without a change.
- The spec has no open question. It names the exception of the check endpoint and the stored sender at a change.
