# Invokers access: the plan

## Approach
Each invoker document holds its owner and a list of ACL entries (plan decision 1). The access-control model of `common.acl` gives the access levels in their order and the ACL entry. It also gives the access level that the owner and the ACL entries give to 1 OpenCelium user. The access control of `core.authz` adds the rule "tenant admin" and gives the same rule as a query condition (plan decision 2). Each operation of the invoker storage names the access level that it needs, and it reads the owner and the ACL entries 1 time. Without access the result is 404, and a low access level goes to the access-denied handler (plan decision 3). Each write is 1 conditional update with the access condition (decision 40). A new part of `core.invoker` gives the 2 access endpoints.

## Modules and packages
- `common.acl`: the access-control model of the Approach. Decision 7 puts it in `common`, and the engine of the connectors spec needs the same access level at runtime.
- `core.authz`: the rule "tenant admin" (decision 22), the access condition and the refusal (plan decisions 2, 3). The caller gives the user ID, because `core.auth` uses `core.authz` (decision 36). The access control gets the roles as authorities (decision 22).
- `core.user`: the lookup of the user ID for a username or an email, in the published type `user::username-lookup`. It gives the user ID only, so no email, role or password hash reaches `core.invoker`.
- `core.auth`: the access-denied handler writes the field `keys` of the access-denied exception (decision 23).
- `core.invoker` adds `authz` to its feature declaration. The parts (design guide, rule 12):
  - `store`, entry: the invoker service. Each operation names the access level of its endpoint (Interfaces and contracts). The service also reads the owner and the ACL entries of 1 invoker, and it sets or removes 1 ACL entry (plan decision 4).
  - `access`, a new part without an entry for another part: the 2 access endpoints and the share service. The share service examines the body, finds the OpenCelium user and refuses the owner. It also gives the response with usernames and writes the log line.
  - `edit`: the change service and the 2 delete endpoints give a refusal for a low access level to the access-denied handler (plan decision 3).
- `execution` and `worker`: no change. The feature runs nothing, so the 2 deployment shapes behave the same.

The seams for the tasks:
- the read and the change of the ACL entries
- the shared reads and the shared writes
- the `everyone` entry, and the tenant admin

## Decisions

1. **The stored form of the ACL entries.** Decision 7 keeps the ACL on the document of the resource. Options:
   - (a) The document holds the owner in 1 field and the ACL entries in 1 list. An entry holds the subject kind, the user ID of a user entry, and the name of the access level.
   - (b) The document holds 1 object with 1 field for each user ID.

   Recommended: (a). In (b) the user IDs are field names, so no index finds the invokers of 1 OpenCelium user. A group entry of the user management adds a subject kind to (a) and changes no stored entry. The connectors and the workflows use the same form. Candidate for section 7 of the architecture document; the architect agent drafts the record.

2. **The place of the 2 forms of the access rule.** The access level serves the field `access` and the access endpoints. The query condition serves the list and each conditional write. Options:
   - (a) The access level in `common.acl`. The access condition, the rule "tenant admin" and the refusal in `core.authz`.
   - (b) `core.invoker` holds the 2 forms, and the connectors spec writes its own.

   Recommended: (a). Decision 22 keeps 1 place in core for a permission, and decision 7 names 4 resources with an ACL. The engine of decision 7 cannot use `core`, so the access level goes to the lower module (3.1). 2 copies of the rule drift, and a drift shows an invoker in the list that the read refuses. Candidate for section 7, in the same record.

3. **How a request gets 404 or 403.** Options:
   - (a) Method security: a permission evaluator of `core.authz` reads the invoker before the endpoint runs.
   - (b) The invoker service reads the owner and the ACL entries 1 time and asks the access control. Without access, the service gives `invoker-not-found`. For a low access level, the access control throws the access-denied exception, and the access-denied handler writes 403 (decision 23).

   Recommended: (b). The download and the delete of a list carry the invoker keys in the body, which method security does not see. 1 read gives 404, 403 and the revision number, so the order of the spec costs no second read. The exception holds the refused invoker keys for the field `keys` (IVA-07.3). Candidate for section 7, in the same record. It extends decision 23 and changes the clause of decision 22 on the 1 place, for a rule on 1 resource only.

4. **1 ACL entry for each subject when 2 shares run at the same time.** A unique index does not work inside 1 document. Options:
   - (a) 1 conditional update of the list. The service makes the new list from the list that it read. The update writes the new list only when the stored list is the list that the service read. A lost race reads the ACL entries again, examines the access again and starts again.
   - (b) A second version number for the list, and a write of the full list with a condition on that number.
   - (c) A transaction.

   Recommended: (a). MongoDB changes 1 document atomically, so the update keeps the rule. The owner does not change, so the condition on the list is also the access condition of a write of an ACL entry. A share does not change the revision number (spec), and (b) adds a second number next to it. Design rule 3 refuses a transaction.

5. **The access levels of `common.acl`.** Decision 7 names 5 access levels, and an invoker uses 4. Options:
   - (a) The model holds the 5 access levels in the order of decision 7. The access endpoints of an invoker accept the 4 access levels of the spec.
   - (b) The model holds the 4 access levels of an invoker. The connectors spec adds `execute` between `view` and `edit`.

   Recommended: (a). The order of the access levels is a contract for each feature with an ACL, and (b) changes it later. The stored form holds the name of an access level, so no option changes a stored entry. The invoker keeps its own list of the accepted access levels, because the spec refuses `execute` and limits `everyone`. Candidate for section 7, in the same record.

## Interfaces and contracts
**The endpoints.** A session JWT is sufficient, and no endpoint needs an RBAC role (open question 1 of the spec, assumption).

| Method and path | Access level |
|---|---|
| `GET /api/invokers`: the own and the shared invokers | The owner, or an ACL entry |
| `GET /api/invokers?all=true`: each invoker of the tenant | The rule "tenant admin", through method security (decision 22) |
| `GET /api/invokers/{key}`, `POST /api/invokers/download` | `view` |
| `PUT /api/invokers/{key}`, `PUT /api/invokers/{key}/operations/{id}`, `PATCH /api/invokers/{key}` | `edit` |
| `DELETE /api/invokers/{key}`, `POST /api/invokers/delete` | `delete` |
| `GET /api/invokers/{key}/access`, `PUT /api/invokers/{key}/access` | `admin` |

The icon endpoints of the icons spec use the same operations of `store`, with `view` and `edit`.

**The error codes.**

| Code | Status code | When |
|---|---|---|
| `invoker-not-found` | 404 | No access (IVA-06). The fixed message names no owner. The download and the delete of a list keep the field `keys`. |
| `access-denied` | 403 | A low access level (decision 23). The delete of a list adds the field `keys` (IVA-07.3). |
| `invalid-access-request` | 400 | A body of another form, and `everyone` with `admin` (IVA-03.2) |
| `unknown-user` | 400 | IVA-04 |
| `ambiguous-user` | 400 | A username that is the email of another OpenCelium user |
| `owner-access-entry` | 400 | IVA-02.3 |

**The stored form.** The `invokers` collection (plan decision 1):
- `owner`: the user ID of the owner.
- `acl`: the ACL entries. An entry has the subject kind `user` or `everyone`, the user ID for `user`, and the name of the access level.
- 1 more index on the tenant and the user IDs of the ACL entries, for the list.

A share does not change the field `revision`, and it has no header `If-Match` (spec). The record changes the clause of decision 40 for a change of an ACL entry.

**The published types.** The types of `common.acl` and `core.authz` in Modules and packages. In `core.authz` also the access-denied exception with the resource keys, and the annotation of the rule "tenant admin". In `user::username-lookup`, `core.user` gives the user ID for a username or an email, or "unknown" or "ambiguous".

**The log line.** Each change of an ACL entry writes 1 line at the log level INFO, with the 4 values of the spec. A request that changes nothing writes no line.

**Settings and properties.** No new setting, secret or bootstrap property.

## Test strategy
- `common.acl`: unit tests with 1 table of cases: the owner, a user entry, an `everyone` entry, 2 entries (IVA-03.3), and no entry.
- `core.authz`: unit tests for the rule "tenant admin" in the 2 deployment modes (IVA-08.1) and for the refusal.
- `core.invoker`: a full-application test runs the same table, and 1 row for the tenant admin, through the list and the read (plan decision 2). That row expects the list of IVA-08.2.
- `core.user`: a full-application test for the lookup. The cases: a username, an email in upper case, a user of another tenant (IVA-04.1), and a username that is the email of another user.
- IVA-01 to IVA-09: full-application tests of the endpoints with MockMvc against MongoDB, with 2 or 3 OpenCelium users of 1 tenant. IVA-01.3 reads the log output.
- Each endpoint gets a test for the rules of a refused request. The 3 changes also get a case without `If-Match` and a case with an old revision number (IVA-06.3, IVA-07.2).
- Plan decision 4: a full-application test sends 2 shares for 1 OpenCelium user at the same time, many times, and expects 1 ACL entry.
- A unit test for the reader of the access body.
- The tests use the fixtures of `testsupport` and no fake.

## Risks
| Risk | How the plan handles it |
|---|---|
| The access level and the access condition drift, so the list shows an invoker that the read refuses. | Plan decision 2. 1 table of cases runs through the 2 forms. |
| An ACL entry changes between the read of the ACL entries and the write. | The write repeats the access condition (decision 40). A write of an ACL entry has the condition on the list of plan decision 4. A write that matches nothing reads the access level again and gives 404, 403 or 412. |
| The change endpoints catch each unexpected exception as `change-failed`, so a refusal of the access control gives 500. | The change result holds the refusal, and the endpoint gives it to the access-denied handler outside that catch. Each change endpoint has a 403 test. |
| An ACL entry changes between the examination and the delete of a list. The delete removes the other invokers, and the response is 204. | Accepted: design rule 3 refuses a transaction over 2 documents. The window is between 2 queries of 1 request. |
| `unknown-user` and `ambiguous-user` show if a username or an email exists in the tenant. | The probe stays inside 1 tenant (decision 15). The spec gives the 2 refusals and no user search. |
| An OIDC username can be an email, so the log line can hold personal data. | Accepted by the spec, which asks for the username. The line holds no user ID and no other value of the user. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 has the record of plan decisions 1, 2, 3 and 5, with the changed clauses of decisions 7, 22 and 40. The open decision "ACL detailed design" names the part that the invokers close.
- Sections 3.1, 3.2 and 3.4 give the access levels and the ACL entries.
