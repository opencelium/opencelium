# Global variables: the plan

## Approach
The new core feature `core.variables` keeps each global variable as 1 tenant document and gives the 7 endpoints of the spec. It follows the patterns of the connector feature. The workflow feature uses the variables feature, and never the reverse (decision 1). At each save, the check of a workflow asks the variables feature for the facts of each global variable that a node names. Before a change that can break a workflow, the variables feature asks a contract that the workflow feature implements. `execution` gives the address of a URL with references. The worker gets no part, so the 2 deployment shapes have the same behaviour.

## Modules and packages

| Package | Content |
|---|---|
| `core.variables.shared` | The reader of a body, the rules of the fields, the read form, the error responses and the body limit. |
| `core.variables.store` | The document, its indexes and its secrets. The make, the read, the list and each write. The ACL entries for the share, and the move to a new owner. |
| `core.variables.edit` | The change and the delete, with the order of their checks. |
| `core.variables.access` | The 2 access endpoints, on the share. |
| `core.variables.facts` | The published operation for the check of a workflow, with the name `variables::workflows`. |
| `core.variables.use` | The 2 contracts that the workflow feature implements, with the name `variables::in-use`. |
| `core.workflow.rules` | The rules for a reference to a global variable, with their codes. |
| `core.workflow.store` | The names of the used global variables in the workflow document (decision 2), and the implementation of the 2 contracts. |
| `core.tenant.json` | The stored form of a JSON value in a tenant document (decision 3), with the name `tenant::json`. The workflow feature uses it too. |
| `execution.request` | The address of the URL of a `request` node. |

The address rule is in `execution`, because the engine must use it at a run (decision 50). The other packages are in `core`, because only core has MongoDB. In `core.variables`, `edit`, `access` and `facts` use `store`. `store` and `edit` use `use`, and each of them uses `shared`.

The feature declaration names `auth`, `authz`, `config`, `share`, `tenant`, `tenant::json`, `user::owned-resources` and `user::username-lookup`. The workflow feature adds the 2 `variables` names. No cycle occurs (decision 36).

## Decisions

1. **The direction between the 2 features.** A save of a workflow needs facts of the global variables. A change of a global variable needs facts of the workflows. Which feature uses the other? Options:
   - (a) The workflow feature uses the variables feature. The variables feature declares the contracts for the facts of the workflows.
   - (b) The variables feature uses the workflow feature.
   - (c) A third feature above the 2 features makes each check.

   Recommended: (a), because decisions 47 and 62 have the same direction. A later use of a global variable in a connector also needs it: with (b), that use makes a cycle. Option (c) opens 2 stores to a third feature. Candidate for section 7 of the architecture document; the architect agent drafts the record.

2. **The search for the workflows that use a global variable.** A reference is a part of a text at any depth of a node. MongoDB has no index for it. Options:
   - (a) The workflow document has 1 more field: the names of the global variables that its nodes name. Each save writes it, and an index makes the search fast.
   - (b) Core reads the nodes of each workflow of the tenant before each such request.
   - (c) The document of the global variable holds the workflow keys that use it.

   Recommended: (a), because 1 write keeps the nodes and the names, so the 2 always agree. Each workflow document has the field from its first write. The field works with each stored form of the nodes. Option (b) can read 5 MB for each workflow. Option (c) needs a write to 2 collections at each save, without a transaction. Candidate for section 7, in the record of decision 1.

3. **The stored form of `value`.** `value` is a JSON value of each type, and no query reads it. Options:
   - (a) The form of MongoDB, with the rule for the reserved keys of decision 3 of the workflows plan.
   - (b) 1 JSON text.

   Recommended: (a), because each JSON value in core then has 1 stored form, and a person can read it in the database. The 2 features use 1 building block for it. The limits of MongoDB apply, so spec.md gets the limits of a draft (workflows spec) for `value` before task 1. Option (b) has no such limit, but it is a second form. Candidate for section 7, in the record of the resource.

4. **The path check.** Warning 2 needs a path and the value of the global variable. Which paths does core examine, and where? Options:
   - (a) The variables feature examines only a definite path, a path that names 1 place (decision 39). It gives yes or no, and never the value. It decrypts no secret.
   - (b) The variables feature examines each path, with the time limit and the memory limit of a connector test.
   - (c) The variables feature gives the value to the workflow feature.

   Recommended: (a). A path with a wildcard or a filter gives a list, and an empty list is also a value. A definite path costs only its own length. Option (b) is expensive for a warning. Option (c) puts values into a second feature.

## Interfaces and contracts

**The endpoints.** The spec gives the paths and the bodies.

| Endpoint | Permission |
|---|---|
| The make | The rule "member", which refuses a deleted sender (decisions 55, 60) |
| The list | A session JWT. `all=true` needs the rule "tenant admin". |
| The read | View |
| The change | Edit |
| The delete | Delete |
| The share and the read of the ACL entries | Admin |

A global variable accepts the 5 access levels, the same as a connector (decision 48).

**The order of the checks of a change.** The access comes first, then `If-Match`, then the body. Then core examines the new workflow keys, and then the use. The first secret write comes after these checks. The write of the document examines the access and the revision number again, and the name.

**The body.** `PATCH` accepts `application/json`, the same as a change of a connector. The reader refuses a key that occurs 2 times in 1 object, as decision 5 of the workflows plan says.

**The error responses.** 2 of them have more fields (decision 23):
- `global-variable-in-use` (409): `workflows` and `hidden`.
- `invalid-global-variable` (400): `errors`, with each field that breaks a rule.

**The published operation** `variables::workflows`. The check gives the sender, the workflow key or none, and the names with their definite paths. For each name, the operation gives:
- if the sender can use it (1 answer for an unknown name and for no `execute`)
- if the workflow limit contains the workflow
- if it is secret, and its addresses
- the paths that find nothing.

It gives no value, no owner and no description. Without `execute`, it gives only the first fact, and if the name is secret. Error 5 needs this, because a stored header can hold a secret after the sender loses `execute`. The rules use it only when the node with the global variable has no change. A new or changed node has error 1, and a reader of its headers gets no error 5. Thus the check shows that a name is secret only for a name in a stored node.

**The 2 contracts** with the name `variables::in-use` are for the current tenant:
- For a name and a list of workflow keys, it gives the use by each workflow that is not in the list. It gives the key and the name of each workflow that the sender can read, and the number of the others.
- For a list of workflow keys, it gives the keys without access for the sender.

**The address of a URL** (`execution.request`). For the `url` of a `request` node, the Request Builder gives the address or nothing (decision 50). A reference or a `:name` part in the scheme, the host or the port gives no address.

**The codes of the check.** A code does not change. Each code has 1 fixed message without a value.

| Spec | Code |
|---|---|
| Error 1 | `global-variable-not-usable` |
| Error 2 | `global-variable-outside-limit` |
| Error 3 | `secret-not-in-header` |
| Error 4 | `secret-address-refused` |
| Error 5 | `secret-read-by-reference` |
| Warning 1 | The code of error 1, 2, 3 or 4 |
| Warning 2 | `global-variable-path-empty` |
| Warning 3 | `credential-not-secret` |

**The document.** The collection `global_variables` has the owner, the ACL entries and the revision number in the form of the connector document. It has the value, or the secret ID of a secret global variable. A unique index on the tenant and the name in lower case keeps the name rule for private global variables too.

**The secrets.** The writes and the deletes follow the order of decisions 45 and 46. Only a request with `value` writes a secret: a change of `secret` to `true` also adds an address, so it must give `value` (GLV-02). A change of `secret` to `false` removes the addresses. Thus core never moves a stored value into the secret storage. A read decrypts no secret. The rule for a new address applies to each sender, so a moved secret global variable needs no move mark (decision 60).

**The move.** The name is unique in the tenant, so a moved global variable keeps its name and its revision number.

**The settings.** No runtime setting and no bootstrap property. Each limit is a fixed value (decision 13).

## Test strategy
The fixtures are `MongoIntegrationTest`, `UserFixture`, `UserRequests`, `SessionJwtFixture`, the workflow fixtures and a new `GlobalVariableRequests`.

| Criterion | Test |
|---|---|
| GLV-01 | Full application (section 6.8): the owner, another OpenCelium user, a deleted sender, and 2 makes of 1 name at the same time. |
| GLV-02 | Full application: each response, the log, the `global_variables` collection and the `tenant_secrets` collection after each write. |
| GLV-03 | Unit: `null` and a missing field. Full application: the keys `a.b`, `$set` and `_class`, the limits of decision 3, and the order of the status codes. |
| GLV-04 | Full application: 1 readable and 2 other workflows, with each refused request. |
| GLV-05, GLV-06 | Unit: each code of the check, with given facts. Full application: the save, the check endpoint and a node without a change. |
| GLV-07 | Unit: the address of URLs with a reference and a `:name` part at each place. Full application: the 3 errors for the owner. |
| GLV-08 | Full application: each endpoint with each access level, and the save with `execute`. |
| GLV-09 | Full application: a delete of the owner, with an ACL entry for the new owner. |

## Risks

| Risk | How the plan handles it |
|---|---|
| A save of a workflow at the same time as a delete, a new name or a new workflow limit keeps a reference that is not correct. | The next read of the workflow shows warning 1. For a secret, this is not sufficient: a stored node can then name a secret with another address. Thus the engine must do the checks again before it sends a secret. |
| Many references make the check slow. | 1 check reads each global variable 1 time. |
| A value reaches a log line through the text of an exception. | The log line has only the class of the exception. No type of the feature shows a value in its text form. |
| An index in a path comes from a LOOP, so core cannot examine the path. | The check gives no warning 2 for that path. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the records of the resource, of the secret and of the 2 contracts.
- Sections 3.3 and 3.4 name the address rule and the variables feature. Each document uses the term "global variable" for "Global Params", but not the text of decision 9.
- A build rule limits `variables::workflows` and `variables::in-use` to the workflow feature.
- The workflows spec names the secret global variable as the answer to its open question 1.
