# Users delete: the plan

## Approach
The admin part of the user feature gets the delete endpoint and its service. The service examines the request (USD-06 to USD-08) and puts a delete mark on the user document. Then it asks the access control for its permission rule a second time. It ends the sessions, removes the TOTP data, deletes the icon and asks each feature with resources to move them to the new owner. It deletes the user document last (spec section "The order"). The user feature declares the contract of the move, and the invoker feature and the connector feature implement it on their own collections. The rule "member" refuses a deleted sender with the status code 401 (USD-09). No part is in `common`, `execution` or `worker`, so the 2 deployment shapes get the same behaviour.

## Modules and packages
All code is in `core`, because only core has MongoDB (section 3.1).

| Package | Content |
|---|---|
| `core.user` | The contract of the move to a new owner (decision 1), as a published type with the name `owned-resources`. |
| `core.user.store` | The delete mark, its effect on the reads of a user, and the delete of the user document (decision 2). |
| `core.user.admin` | The endpoint `DELETE /api/users/{id}`, the delete service with the order of its steps, and its log line. |
| `core.auth.totp` | The start of a TOTP setup gets no OpenCelium user for a user document with the delete mark. |
| `core.invoker.store` | The implementation of the contract on the `invokers` collection. |
| `core.connector.store` | The implementation of the contract on the `connectors` collection, and the move mark of a connector (decision 3). |
| `core.connector.values` | The kept-credential rule with the move mark (decision 3). |
| `core.authz` | The rule "member" refuses a deleted sender (decision 4). In the self-host mode, the rule of the icon of an OpenCelium user refuses a deleted sender with the status code 401 (USD-09). The delete asks the rule "tenant admin" with the stored sender a second time (decision 2). |

The features `invoker` and `connector` add `user::owned-resources` to their feature declarations. They use `user` already, so no cycle occurs (decision 36). The user feature uses no type of the 2 features, the same as in decisions 47 and 56. The workflow feature implements the contract when its resources get an owner.

## Decisions

1. **The place of the move.** Which building block moves the resources of the deleted OpenCelium user? Options:
   - (a) The user feature declares 1 contract. The feature of each resource with an owner implements it on its own collection. The delete service calls each implementation.
   - (b) A contract of the share feature.
   - (c) A new feature package above the user feature, the invoker feature and the connector feature.

   Recommended: (a), because the feature of a resource writes its owner and its ACL entries (decision 41). The share feature uses the user feature, so the user feature cannot call it (decision 36). Option (c) opens 2 stores to a third feature. Candidate for section 7 of the architecture document; the architect agent drafts the record.

2. **2 deletes at the same time, and the delete mark.** 2 admins can delete or lock each other at the same time. How does core keep 1 tenant admin? Options:
   - (a) The first write puts a delete mark on the user document. After that write, the delete asks the access control for the rule "tenant admin" with the stored sender a second time. A refusal removes its own delete mark, and the response is that of decision 56. A user document with the delete mark counts as a deleted user for the stored sender, the TOTP setup and the set of an icon. It counts as a locked user for the login, the refresh and the last admin rule.
   - (b) 1 guard document for each tenant, as a lock with a time limit.
   - (c) A MongoDB transaction.

   Recommended: (a), because a write before a read on each side lets at most 1 of 2 such requests continue. It needs no new collection and no lock that expires, the same as the last admin rule. In a rare case the 2 deletes both stop, and the admin sends the request again. A delete that stops leaves a locked user, so the password alone starts no session after the removal of the TOTP data. Option (c) needs a replica set, and design guide rule 3 refuses it. Candidate for section 7, in the record of decision 1.

3. **The kept credentials of a moved connector.** How does the rule of decision 46 apply to the new owner (USD-04)? Options:
   - (a) The move puts a move mark on the connector document. With the mark, the kept-credential rule applies to the owner as to each other OpenCelium user (decisions 46, 50, 52). A change of the values that gives each kept credential removes the mark.
   - (b) The connector document keeps the user ID of the OpenCelium user who gave the kept credentials.
   - (c) The move deletes each kept credential.

   Recommended: (a), because it adds 1 condition to the rule and changes nothing for a connector that did not move. Option (b) changes the rule for a change by the tenant admin. Option (c) is against the spec section "The move to a new owner". Candidate for section 7, in the record of decision 1. It changes the clause of decisions 46 and 50 on the owner, for a connector with the move mark only.

4. **The sender at a make.** A deleted sender must get the status code 401 at a make and an upload (USD-09). Where does core read the sender? Options:
   - (a) The rule "member" reads the stored sender in the self-host mode. A deleted sender gets the response of decision 56. The roles of the session JWT apply, and the stored lock state and the stored roles do not.
   - (b) The rule "member" with the stored sender, as decision 56 gives it: a lock and a removed role also apply at once.
   - (c) A check at the start of each make in the service of the feature.

   Recommended: (a), because the spec limits the effect to a deleted sender, and each other request accepts the session JWT until it expires. Option (b) refuses a locked sender at a make, which a tester sees, and the spec is at its budget of 9 criteria. Option (c) breaks decision 22. The cloud mode reads no stored sender, the same as decision 56. Candidate for section 7, in the record of decision 1. It changes the clauses of decision 56 on the rule with the stored sender and on the responses, for the rule "member" only.

5. **The search for the ACL entries of the deleted OpenCelium user.** USD-03 removes the entries from each invoker and each connector of the tenant. Options: (a) a query on the field `acl` without a new index; (b) a new index on the subject of an ACL entry. Recommended: (a), because a delete of an OpenCelium user is rare, and an index adds cost to each write of a resource. The query stays in the tenant limit of the tenant-document access (decision 15).

## Interfaces and contracts

**The endpoint.**

| Method and path | Purpose | Permission |
|---|---|---|
| `DELETE /api/users/{id}?newOwner={userId}` | USD-01 to USD-08: status code 204. The query parameter is optional. The path part `me` names the sender. | "tenant admin" with the stored sender (decision 56) |

The code of the endpoint names the error codes of each status code (decision 43).

**The contract of the move** (`core.user`, name `owned-resources`). For 1 OpenCelium user and 1 new owner of the current tenant, an implementation does 2 things:
- It moves each resource of the OpenCelium user to the new owner, with the name rule and the revision rule of USD-05. It removes the ACL entry for the new owner from each moved resource (USD-04).
- It removes the ACL entries for the OpenCelium user from each resource of the tenant (USD-03).

A second call completes a call that stopped. The contract gives no field of a resource to the user feature.

**The stored fields.**
- The user document gets the delete mark: the user ID of the sender of the delete (decision 2).
- The connector document gets the move mark (decision 3).
- The 2 names have no secret word (decision 25).

**No new index, setting or bootstrap property.** Decision 5 gives the query of the ACL entries. The `invokers` and `connectors` collections have a unique index on the tenant, the owner and the name already. The name rule of USD-05 uses it.

## Test strategy
Each test that touches MongoDB is a full-application test against the local MongoDB (section 6.8). The fixtures are `MongoIntegrationTest`, `CloudStart`, `UserFixture`, `UserRequests`, `LoginRequests`, `SessionJwtFixture`, `TotpFixture`, `InvokerRequests`, `InvokerFiles`, `ConnectorRequests` and `IconRequests` of `testsupport`.

| Criterion | Test |
|---|---|
| USD-01, USD-02 | Full application: the delete, the refresh, the local login, the log line, the icon, the secrets of TOTP and the `sessions` collection. |
| USD-03, USD-04 | Full application: invokers and connectors of 3 OpenCelium users with ACL entries, and a connector change by the new owner. Unit: the kept-credential rule with the move mark. |
| USD-05 | Full application: the names `_2` and `_3`, and the revision numbers. Unit: the numbered connector name at the length limit. |
| USD-06, USD-07 | Full application: each refusal, with a read of each collection after the refusal. |
| USD-08 | Full application: a sender without `ADMIN`, and a start in the cloud mode. |
| USD-09 | Full application: a valid session JWT of a deleted OpenCelium user at each listed request. Unit: the rule "member" with a fake of the stored sender. |
| Decision 2 | Full application: 2 admins delete each other, or 1 deletes and 1 locks, at the same time, many times. The tenant always keeps 1 unlocked admin. A login of a user with the delete mark fails. A second delete completes a stopped delete. |

## Risks

| Risk | How the plan handles it |
|---|---|
| A make by the deleted OpenCelium user, or a delete of the new owner, at the same time as the move keeps a resource with a deleted owner. | The tenant admin keeps Admin on it, and the list with `all=true` shows it (decision 41). |
| A set of the icon at the same time as the delete keeps an icon of a deleted user ID. | The rule of the user icon refuses a user with the delete mark, so only a set before the mark can do this. The conditional write of a TOTP setup examines the delete mark, so a TOTP setup cannot do this. |
| 2 admins delete the same OpenCelium user with 2 new owners at the same time. | The resources can go to the 2 new owners. |
| A delete stops between 2 steps. | Each step can occur again. The user document stays with the delete mark, as a locked user, and a second delete completes it. |
| Core stops after 2 admins put a delete mark on each other, before the refusal removes the mark. | With no third admin, no admin passes the rule or logs in. An operator removes the mark in the database. The record names this accepted risk. |
| A secret delete of TOTP is not successful. | The delete continues and writes a warning to the application log, the same as decision 46. |
| The query of decision 5 reads each document of a collection. | It runs only at a delete, and it reads only the documents of 1 tenant. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the record of decisions 1 to 4.
- The notes of decisions 40, 41, 42, 46, 50, 55 and 56 cite the new record.
- Section 3.4 names the delete in the rows "Users", "Access control", "TOTP of the local login", "Invoker storage", "Connector storage" and "Icons".
- The writing guide has the names "delete mark", "move mark" and "move", and the new definition of "owner".
