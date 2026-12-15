# Connectors access: the plan

## Approach
The connector endpoints already ask the access control with the owner and the ACL entries of each connector (decision 41). Thus COA-01, COA-03, COA-04, COA-05, COA-08 and COA-09 get tests, and the code changes only where a test fails. The new parts are the 2 access endpoints and the list. The access part of the invoker feature already holds the rules of a share, for example the body, the owner rule and the log line. A new feature package `core.share` gets these rules, and the invoker feature and the connector feature use it (plan decision 1). It declares 1 contract, and each feature implements it on its own collection (design guide, rule 6). The list gives the access level of each list entry, and `all=true` gives each connector to the tenant admin.

## Modules and packages
All code is in `core`. The ACL entries are in the connector documents, and only `core` has MongoDB (decision 9). `common.acl` already holds the 5 access levels and the calculation of decision 41, so `common` gets no type. The engine uses `execute` only with the workflow specs, so `execution` gets no type. The 2 deployment shapes behave the same, because no part of the feature uses the transport.

| Package or part | Responsibility | API |
|---|---|---|
| `core.share` (new feature package) | The share of 1 resource with an ACL: the body of an access endpoint, the OpenCelium user of the body, the owner rule, the changed ACL list and the tries of the conditional replace, the log line, and the read form with usernames. | 1 service with 2 operations, the read and the share; the contract; the values of their signatures. |
| `core.authz` | The stored form of the ACL entries: the names of the fields, and the mapping between the stored list and the access rule (plan decision 2). | the types of the stored form |
| `core.connector`, part `access` (new) | The 2 access endpoints of the connectors (design guide, rule 12). | none |
| `core.connector`, part `store` | The implementation of the contract of `core.share` on the `connectors` collection. The list with `access` and with `all=true`. | the service of the part |
| `core.invoker`, parts `access` and `store` | The 2 access endpoints of the invokers call `core.share`. The part `store` implements the contract on the `invokers` collection. | the service of the part `store` |

`core.share` uses `auth`, `authz`, `config` and `user::username-lookup`. It uses no feature with a resource. Thus the dependencies go from `invoker` and `connector` to `share`, and never back (decision 36). Each feature keeps its repository (decision 16), its endpoints and its error code for an unknown key.

A refactoring PR comes before task 1. It moves the share rules of the invoker feature into `core.share`, and the 2 copies of the stored-form mapping into `core.authz`. The full-application tests of the invoker access endpoints stay as they are in that PR. Thus they show that the invoker endpoints keep their behaviour.

## Decisions

1. **The place of the share rules.** The connectors need the rules of the invoker access endpoints, with 1 more access level. Options: (a) A new feature package `core.share` holds the rules, and it declares 1 contract that each feature with an ACL implements. (b) A new part `access` of the connector feature holds a copy of the rules. (c) `core.authz` holds the rules. Recommended: (a). The spec gives the 2 features the same rules, log line and response, and the workflows come next. 2 copies get out of step, for example in the printable form of a username in the log line. Option (c) makes a dependency cycle, because `core.user` uses `core.authz`. Decision 41 also says that the access control writes nothing. Candidate for section 7 of the architecture document: it extends decisions 16, 36 and 41. The architect agent drafts the record.

2. **The mapping of the stored ACL entries.** 2 features hold a copy of the mapping. It maps the stored list to the access rule. Options: (a) 1 mapping in `core.authz`, next to the names of the stored form. (b) 1 copy in each feature, and the contract gives `core.share` the access rule and the stored list. Recommended: (a). Decision 41 gives each resource 1 stored form, and `core.authz` already holds its names. `core.share` builds the new stored list for the conditional replace, so it must know the stored form. An unreadable stored entry then gets 1 error for each resource.

## Interfaces and contracts

| Method and path | Purpose | Permission |
|---|---|---|
| `GET /api/connectors/{key}/access` | Read the owner and the ACL entries: COA-02, COA-08 | `admin` on the connector |
| `PUT /api/connectors/{key}/access` | Set, change or remove 1 ACL entry: COA-01, COA-02, COA-09 | `admin` on the connector |
| `GET /api/connectors` | The list, with `access` in each list entry: COA-03, COA-06 | an access level on each connector of the list |
| `GET /api/connectors?all=true` | Each connector of the tenant: COA-07 | the rule "tenant admin" |

- A session JWT is sufficient for each endpoint. The method security applies the rule "tenant admin" to `all=true` (decisions 22, 41), the same as for the list of the invokers.
- The other connector endpoints keep the access levels of the connectors-edit spec. No endpoint of this feature needs `execute`. The connectors-test spec uses it.
- The access endpoints have the error codes of the invoker access endpoints: `invalid-access-request`, `unknown-user`, `ambiguous-user` and `owner-access-entry` with 400, and `access-denied` with 403. An unknown connector gets `connector-not-found` with 404. `core.share` gives the 4 codes with 400, so the 2 features have 1 copy of them.
- The contract of `core.share` gives, for 1 resource key of the current tenant and the sender:
  - the owner and the stored ACL list, only when the sender has `admin`
  - 1 conditional replace of that list, which keeps the revision number (decision 41)
  - the access levels that the resource accepts, and the word for the resource in the log line
- The feature of the resource gives the owner and the ACL entries to the access control and names `admin` (decision 41). Without an access level, the contract gives nothing. Thus no caller of the contract gets an ACL entry without `admin` (design guide, rules 3 and 4).
- The conditional replace has the access condition with `admin` (decision 41). It keeps the new list only when the stored list is the list that `core.share` read.
- A connector accepts the 5 access levels of decision 41. An ACL entry for all OpenCelium users accepts `delete` or lower, the same as for an invoker.
- Candidate for section 7: the access levels of a connector and the meaning of `execute` close a part of the open decision "ACL detailed design". The spec asks for this record, and the architect agent drafts it. The record also holds 1 exception to decisions 41 and 47. A 409 of a change by another OpenCelium user shows a connector name of the owner.
- No runtime setting, no bootstrap property, no new index and no new dependency. The body limit of the access endpoints is a value of the code in `core.share` (decision 13).

## Test strategy

| Criterion | Test |
|---|---|
| COA-01 | Full-application tests: an OpenCelium user with `edit` changes the fields. A delete and a share get 403. A share keeps the `ETag`. A connector name of the owner gets 409. |
| COA-02 | Full-application tests of the 2 access endpoints: `none` removes the ACL entry, then 404. The log line through the output capture of Spring Boot. 400 for the owner, an unknown OpenCelium user and `everyone` with `admin`. Unit tests of the body with `execute`. |
| COA-03 | Full-application tests: an OpenCelium user with `execute` reads `****`, gets 403 for a change and a delete, and sees `execute` in the list. |
| COA-04 | Full-application tests: an OpenCelium user with `admin` and one with `edit` change values or turn off the TLS certificate check without the kept credentials. They get 400, and the `tenant_secrets` collection stays as it is. |
| COA-05 | Full-application tests: `edit` without invoker access gets 404 with the invoker key for the values, 200 for the fields, and 404 for the invoker read. |
| COA-06, COA-07 | Full-application tests of the list: an ACL entry for 1 OpenCelium user, for all OpenCelium users, 2 ACL entries, `all=true` for the tenant admin, and 403 for another OpenCelium user. |
| COA-08 | Full-application tests for each connector endpoint and the 2 access endpoints: the same 404 as for an unknown key, also without `If-Match`. |
| COA-09 | Full-application tests: `view` gets 403 for a change, also with an old revision number, for a delete, for a share, and for a list delete that names the key. |

- The refactoring PR moves the unit tests of the body and of the share rules into `core.share`.
- A test gives an ACL entry through `PUT /api/connectors/{key}/access`, not through a write to MongoDB. Thus each test uses the path of a real share.
- The tests of COA-01, COA-03, COA-04, COA-05, COA-08 and COA-09 examine code of the connectors and connectors-edit specs. They can pass before a new line of code.
- The fixtures and the fakes of `testsupport`:
  - the MongoDB test base, the login requests and the OpenCelium user fixture
  - the requests of the connectors, with 1 new request for a share
  - the requests of the invokers and the invoker files
  - the check of the OpenAPI descriptions

## Risks

| Risk | How the plan handles it |
|---|---|
| The refactoring changes the behaviour of the invoker share. | The full-application tests of the invoker access endpoints stay as they are in the refactoring PR. |
| 2 shares of 1 resource at the same time lose 1 ACL entry. | The conditional replace compares the stored list. `core.share` reads the list again and tries again, with a fixed number of tries. |
| The access level of the sender drops during a share or a change. | The conditional replace of a share has the access condition with `admin`. Each change and each delete carries the access condition (decisions 40, 41). |
| A feature calls the contract and reads the ACL entries of any resource. | The implementation of the contract examines `admin` for the sender, and gives nothing without it. |
| A share names an OpenCelium user of another tenant. | The OpenCelium user of the body comes from the current tenant only. An ACL entry holds no tenant ID (decision 41). |
| An OpenCelium user with `edit` sends a kept credential to a new address. | The kept-credential rule applies to each OpenCelium user except the owner (decision 46, COA-04). |
| A shared OpenCelium user sees the invoker key and the item names, or a connector name of the owner through 409. | The spec accepts the 2 disclosures. Decision 44 records the first, and the record of the access levels of a connector records the second. |
| A username fakes a log line. | `core.share` writes the printable form of each username, the same as the invoker share. |
| `all=true` gives a long list in a large tenant. | The list has no limit, the same as the list of the invokers. The connectors spec gives no limit. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 has the record of plan decision 1 and the record of the access levels of a connector. The open decision "ACL detailed design" keeps only the parts that this feature does not close.
- The notes of decisions 7, 41, 44 and 47 point to the 2 new records.
- Section 3.4 has a building block for the share. The access control has the building block of the stored form. The connector storage names the access endpoints, the access levels of a change and of a delete, and the list with `all=true`.
- The writing guide entry "share" names each resource with an ACL.
