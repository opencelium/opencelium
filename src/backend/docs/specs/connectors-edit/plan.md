# Connectors edit: the plan

## Approach
A new part `edit` of the connector feature holds the 4 endpoints and the order of the checks. The part `store` makes each write complete. It writes the secrets, does the conditional update of decision 40 and deletes the secrets, in the order of plan decision 1. The part `values` gets the rules of a change: the merge of the body, the value rules and the kept-credential rule. The kept-credential rule compares only public texts and item names, so a change decrypts no secret. The invoker feature declares a contract that names the invoker keys in use, and the connector feature implements it (design guide, rule 6). Thus an invoker delete gets 409, and the invoker feature uses no connector type. The read of the connectors spec already follows the invoker, so the tasks give COE-08 only its tests.

## Modules and packages
All code is in `core`. The feature changes stored connectors and their secrets, and only `core` has MongoDB and the secret storage (decisions 9, 33). The engine reads no change of a connector, so `common` and `execution` get no type. The 2 deployment shapes behave the same, because no part of the feature uses the transport.

The parts of `core.connector` (design guide, rule 12):

| Sub-package | Responsibility | API for the other parts |
|---|---|---|
| `store` | The make, the read, the list, and each write of a connector and of its secrets. It also implements the invoker contract, because it owns the `connectors` collection. | 1 service: the read for a change, the change of the fields, the change of the values, and the delete of 1 connector or of a list. A result gives the names of the items with a secret, never a secret ID. |
| `edit` (new) | The 4 endpoints, the body of each change and of a list delete, and the order of the checks. | none |
| `values` | The value rules of a make and of a change, the kept-credential rule, and the read form of the values. | 1 service |
| `shared` (new) | The error responses, the read form of a connector and the body limit, which `store` and `edit` use. | the types themselves |

The dependencies go from `edit` to `store`, `values` and `shared`, and from `store` to `values` and `shared`. The change of the values of `store` calls the kept-credential rule itself, so no caller keeps a change without it (design guide, rule 3).

The invoker feature gets a new sub-package with the contract, as a published type that the build limits to the connector feature (decision 36). The part `store` of the invokers calls each implementation. The reader of the header `If-Match` moves to `core.config` (plan decision 3).

## Decisions

1. **The order of the writes.** In which order does a change of the values or a delete write the secrets and the connector document? Options: (a) A change keeps each new secret first, then 1 conditional update writes the document, then core deletes each replaced or removed secret. A delete deletes the document first, then its secrets. (b) A change writes the new value into the old secret, with the same secret ID, and a delete deletes the secrets first. Recommended: (a). The secret provider SPI has no operation that changes a secret (decision 24). With (a), a refused update changes no stored secret, and core deletes only the new secrets. A connector document never holds the ID of a deleted secret. Candidate for section 7 of the architecture document: it extends decision 45. The architect agent drafts the record, with the kept credential that the spec asks for.

2. **A secret delete that fails after the document write.** Core changes or deletes the connector document, and then a secret delete fails. What does the response show? Options: (a) The status code stays 200 or 204. Core writes 1 warning to the application log with the connector key and the number of secrets, and no secret ID. (b) The status code is 500. Recommended: (a). The change or the delete is complete, and no document names that secret. With 500, an HTTP client sends the change again and gets 412, and the secret also stays. Candidate for section 7, in the record of plan decision 1, which extends the accepted risk of decision 45.

3. **The reader of the header `If-Match`.** Options: (a) Move the reader of the invoker feature to `core.config`, as a type of its API. (b) Write a second reader in the connector feature. Recommended: (a). Decision 40 gives 1 rule for each resource with an ACL, and the workflows also use the reader. 2 readers can differ, for example on a weak `ETag`. The move changes no behaviour of the invoker endpoints.

4. **The place of the change and the delete.** Which part holds them? Options: (a) A new part `edit`, with a sub-package `shared` for the error responses and the read form. (b) The part `store`. Recommended: (a). It repeats the parts of the invoker feature. The connectors-access and connectors-test specs add parts that also use these shared types. With (b), 1 service holds 7 operations.

5. **A change of `tlsCertificateCheck` to `false`.** When is a body a change to `false`? Options: (a) The stored value is `true`, and the value after the change is `false`. (b) Each body with `false`, also when the stored value is `false`. Recommended: (a). A connector that sends without the TLS certificate check already gets no new risk from the body. Thus the log line shows a real change, and the kept-credential rule asks for no credential.

6. **A make during an invoker delete.** The check of the invoker keys in use and the invoker delete are 2 operations. A make between them keeps a connector of a deleted invoker. Options: (a) Accept this result. (b) The invoker delete first sets a mark on the invoker, and a make refuses an invoker with the mark. Recommended: (a). The read already shows such a connector without values and without missing items, and its owner can delete it. Option (b) changes the invoker document and the make of a closed feature. It also must remove the mark after a refused delete or a stop.

## Interfaces and contracts

| Method and path | Purpose | Access level on the connector |
|---|---|---|
| `PATCH /api/connectors/{key}` | Change the fields: COE-01, COE-02 | `edit` |
| `PATCH /api/connectors/{key}/values` | Change the values: COE-03, COE-04. Also `view` on the invoker. | `edit` |
| `DELETE /api/connectors/{key}` | Delete 1 connector: COE-06 | `delete` |
| `POST /api/connectors/delete` | Delete a list of connectors: COE-06 | `delete` on each connector |

- A session JWT is sufficient for each endpoint, without an RBAC role. The owner and the tenant admin have Admin (decision 41), so they pass each level. The level names follow the table of the connectors-access spec.
- The 2 change bodies accept `application/merge-patch+json` and `application/json`, the same as the change of some parts of an invoker.
- The status codes come in this order: 404 of the connector, 403, 404 of the invoker (values only), 428 and 412, then 400. Decisions 40 and 41 and the connectors-access spec give this order.
- The fixed body limit of the connector endpoints applies to the 4 endpoints (decision 13).
- The more fields of an error response (decision 23):
  - `invoker-in-use` (409) has `keys`, with each invoker key in use.
  - `connector-not-found` (404) of a list delete has `keys`, with each unknown connector key of the body.
  - `invalid-connector` (400) keeps `errors`. A missing kept credential is 1 entry, with the item name and a problem code.
- The new contract of the invoker feature gives, for a list of invoker keys, the keys that a connector of the current tenant uses. It gives no other field of a connector.
- The `connectors` collection gets a second index, not unique, on the tenant and the invoker key. Thus the query of the invoker keys in use reads no other connector.
- Candidate for section 7: the contract, the index and the 409 extend decisions 36 and 44, and they change a clause of decision 41. The architect agent drafts the record.
- No runtime setting, no bootstrap property and no change of the secret provider SPI.
- The spec names the fields `acceptAddresses` and `proxy`. The connectors-test spec and the proxy spec add them, with their kept-credential rules. In this feature, the body of a change of the values refuses them with 400.

## Test strategy

| Criterion | Test |
|---|---|
| COE-01, COE-02 | Full-application tests: the fields change, the `ETag`, 400 for another field, 409 for a name of the same owner. A slice test of the controller for the media types and 413. |
| COE-03 | Unit tests of the change rules of `values`: replace, remove, the defaults, the move of a stored text into the secret storage. Full-application tests: the `tenant_secrets` collection after the change, 400 keeps nothing, 404 without `view` on the invoker. |
| COE-04 | Unit tests of the kept-credential rule: a public value, a default, `tlsCertificateCheck` (plan decision 5), the owner. A full-application test with the tenant admin. |
| COE-05 | Full-application tests of the 2 change endpoints. The unit test of the reader moves with it. |
| COE-06 | Full-application tests: the read after the delete, the `tenant_secrets` collection, a list with an unknown key. |
| COE-07 | Full-application tests of the delete of 1 invoker and of a list, also 404 and 403 before 409. |
| COE-08 | A full-application test: an invoker change, then the read of the connector. |
| COE-09 | Full-application tests for each endpoint: another OpenCelium user gets 404, and the tenant admin passes. |

- Unit tests of the service of `store` give the order of plan decision 1 and the result of plan decision 2. A fake secret provider fails a write or a delete.
- The tests of the part "new accepted addresses" of COE-04 come with the connectors-test spec, and the tests of the proxy with the proxy spec.
- The fixtures and the fakes of `testsupport`:
  - the MongoDB test base, the login requests and the OpenCelium user fixture
  - the requests of the connectors and of the invokers, the invoker changes and the invoker files
  - the gated secret provider
  - the check of the OpenAPI descriptions

## Risks

| Risk | How the plan handles it |
|---|---|
| A non-owner sends a kept credential to a new address. | The kept-credential rule runs before each write, against the stored connector of the revision of `If-Match`. The conditional update keeps the change only at that revision, so a change between the read and the write gets 412. |
| The invoker changes between the read of its items and the write. | The read form follows the items at each read (decision 44). A value in the secret storage stays there, and a stored text of a protected item shows the mask. The next change of the values moves the text into the secret storage. |
| A list delete meets a change of the same connector. | Core reads and deletes each connector in 1 operation, so it deletes the secrets that the deleted document holds. |
| Core stops between 2 writes. | A ciphertext without a connector stays. The record of plan decision 1 extends the accepted risk of decision 45 to it. Plan decision 1 keeps each connector document from a missing secret. |
| The access level drops during a request. | The conditional update and each delete carry the access condition with the level (decisions 40, 41). |
| The query of the invoker keys in use reads the connectors of each owner. | It gives only invoker keys, and it runs after the access check of the invoker delete. |
| A connector name or a username fakes a log line. | The log line of `tlsCertificateCheck` uses the same printable form as the log line of the make. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 has the records of plan decision 1 with the kept credential, and of the invoker in use. Section 3.4 gives the change and the delete of a connector, and the invoker delete with 409.
