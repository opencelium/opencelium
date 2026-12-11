# Invokers edit: the plan

## Approach
The 3 changes go through 1 path. Core reads the stored invoker and writes its JSON form. A change of 1 operation or a `PATCH` request merges its body into that JSON form. A change of the full invoker uses its body as the JSON form. Core reads the JSON form into the element tree of the invoker format. The depth limit, the structure check, the model builder and the rules of the upload examine the full tree (IVE-06). Each error gets the JSONPath of its element. 1 conditional update on the invoker key, the owner and the revision number keeps a valid result. A delete removes the documents of the owner by their invoker keys. The `GET` read and each change give the revision number in the header `ETag`.

## Modules and packages
All parts are in `core`, in the feature package `core.invoker`. The feature changes stored invokers, and only `core` has MongoDB. Nothing goes to `execution` or `common`: a change sends no request, and the engine reads no revision number. The 2 deployment shapes get the same behaviour, because a worker does not read or change a stored invoker (decision 9).

The parts (design guide rule 12):

| Part | Responsibility | Change |
|---|---|---|
| `core.invoker.edit` | The 3 change endpoints and the 2 delete endpoints. The merge of a body into the JSON form, the header `If-Match`, the error responses of a change. | New part. Its entry service uses only the entry classes of `json`, `check` and `store`. |
| `core.invoker.json` | Reads a JSON form into the element tree, through the format description. Gives the JSONPath of an element path. It is the 1 place of the relation between the JSON form and the elements. | It writes and reads the JSON form. |
| `core.invoker.check` | The check of an element tree without a file: the depth limit, the structure check, the model builder, the rules and the size limit of the XML form. | A second input of the check. |
| `core.invoker.store` | The conditional replace with the revision number, the delete of 1 invoker key or a list, the header `ETag` of the read. | New operations of its entry service. |

The feature package keeps the error codes, the check result and the setting `invokers.max-size-mb`. The feature declaration of `core.invoker` names no new feature.

## Decisions

1. **The check of a JSON form.** How does a change get the check of the upload (IVE-06)? Options:
   - a. Read the JSON form into the element tree, through the format description. Then the check of the upload examines the tree.
   - b. Bind the JSON form to the invoker model, write its XML file, and examine that file.

   Recommended: a. The format description is the 1 source of the structure (decision 37). Option a gives all errors in 1 response. Option b stops at the first error of the bind.

2. **The place of the change logic.** Options:
   - a. A new part `core.invoker.edit` with its own entry service.
   - b. More operations in the entry service of `store`.

   Recommended: a. The merge and the header `If-Match` are not storage. The service of `store` already holds the upload, the list, the read and the download. The new part follows design guide rules 1 and 12.

3. **The revision number of other resources.** Options:
   - a. A rule for each resource of decision 7: a revision number in the document, a strong `ETag`, a mandatory `If-Match`, 412 and 428.
   - b. A rule for the invokers only.

   Recommended: a. Connectors and workflows have the same risk of a lost change, and 1 rule keeps the HTTP clients simple. The settings API is outside the rule (decisions 24, 30). Candidate for section 7 of the architecture document; the architect agent drafts the record.

4. **The media type of a `PATCH` request.** Options:
   - a. `application/merge-patch+json` (RFC 7396) and `application/json`.
   - b. `application/merge-patch+json` only.
   - c. `application/json` only.

   Recommended: a. The rules of the scope are the rules of a JSON merge patch, and many HTTP clients send `application/json` by default. Another media type gets 415.

5. **The size limit of a body.** Options:
   - a. Core reads the body through a counter and stops at the limit `invokers.max-size-mb`.
   - b. Core compares the header `Content-Length` with the limit.
   - c. A fixed limit of the servlet container.

   Recommended: a. A chunked body has no `Content-Length`, and the limit is a runtime setting (decisions 13, 37). Candidate for section 7 of the architecture document, in the record of decision 3 of this plan, as the spec asks.

## Interfaces and contracts

**Public types.** No new public class. The entry classes get new operations:
- `edit`: the 3 changes and the 2 deletes.
- `json`: the read of a JSON form into the element tree, and the JSONPath of an element path. An element of a JSON form has no line number.
- `check`: the check of an element tree.
- `store`: the conditional replace and the delete. The replace gives each result itself: kept, unknown invoker key, other revision number, name in use (design guide rule 3).

**Endpoints.** Each endpoint needs a session JWT (open question 1 of the spec). The repository limits each read and each write to the owner (IVE-09).

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/invokers/{key}` | The read, with the header `ETag` (IVE-04) |
| `PUT` | `/api/invokers/{key}` | A change of the full invoker (IVE-01) |
| `PUT` | `/api/invokers/{key}/operations/{id}` | A change of 1 operation (IVE-02) |
| `PATCH` | `/api/invokers/{key}` | A change of some parts (IVE-03) |
| `DELETE` | `/api/invokers/{key}` | The delete of 1 invoker (IVE-08) |
| `POST` | `/api/invokers/delete` | The delete of a list (IVE-08) |

The order of the examinations of a change:
1. The invoker key and the access: 404.
2. The header `If-Match`: 428, and 412 when the stored invoker has another revision number.
3. The media type and the size of the body: 415 and 413.
4. The body, the check and the update: 400, 404 (unknown operation ID), 409, and 412 (a change after the read).

The invokers-access spec keeps this order. A delete examines no header `If-Match` (open question 2 of the spec). A delete of a list examines all invoker keys in 1 count, then deletes with the same condition, without a transaction (design guide rule 3).

**Error codes.** Each error response has the problem-details form (decision 19).

| Error code | Status | Use |
|---|---|---|
| `invalid-change-body` | 400 | The body is not a JSON object, or a `PATCH` body breaks IVE-03 |
| `operation-id-mismatch` | 400 | IVE-02, sub-item 1 |
| `invalid-invoker` | 400 | IVE-06. More field `errors` (decision 23), 1 item for each error with `path`, `code` and `message` |
| `invalid-delete-request` | 400 | A delete body outside the scope |
| `invoker-not-found` | 404 | An unknown invoker key. For a list, the field `keys` names the unknown invoker keys |
| `operation-not-found` | 404 | IVE-02, sub-item 2 |
| `invoker-name-in-use` | 409 | IVE-07 |
| `revision-mismatch` | 412 | IVE-05 |
| `invoker-too-large` | 413 | The body is larger than `invokers.max-size-mb` |
| `unsupported-media-type` | 415 | Decision 4 of this plan |
| `revision-required` | 428 | IVE-05, sub-item 2 |

A result above the limit is the check error `invoker-too-large` in the field `errors` of `invalid-invoker`.

**Settings and properties.** No new setting and no new bootstrap property. The feature reads the installation setting `invokers.max-size-mb` at each change.

**Storage.** The `invokers` collection keeps its fields. The field of the revision number and the unique index on the owner and the name key exist. The index gives IVE-07 without a lookup before the write.

## Test strategy

| Criteria | Test kind | What the test examines |
|---|---|---|
| IVE-01, IVE-02, IVE-03 | Unit | The merge of an operation and of a `PATCH` body into the JSON form |
| IVE-01, IVE-02, IVE-03 | Full application | Each change endpoint against MongoDB, with the response and the stored invoker |
| IVE-04, IVE-05 | Full application | The header `ETag` after an upload, a replace and a change; 412 and 428; an old revision number with a body error gets 412; 2 changes with 1 revision number, of which 1 passes |
| IVE-06 | Unit | The JSON reader and the JSONPath of an element, with the depth limit, each structure error and 1 error of each rule group |
| IVE-06 | Full application | 400 with the JSONPath; 413 and the size error with a setting value of 1; no value of the body in the log |
| IVE-07 | Full application | A name in use in other upper case and lower case; a change of the case of the same invoker |
| IVE-08 | Full application | The delete of 1 invoker key and of a list; an unknown invoker key in a list |
| IVE-09 | Full application | 2 OpenCelium users; each change and each delete of the other invoker gives 404 |

The full-application tests use `LocalMongo`, `MongoIntegrationTest`, `InvokerRequests`, `SettingsRequests`, `SessionJwtFixture`, `UserFixture` and `InvokerFiles` of `testsupport`. The unit tests of the JSON reader use the JSON form of the files of `InvokerFiles`.

## Risks

| Risk | How the plan handles it |
|---|---|
| The JSON reader and the JSON form disagree on a part, so a valid read gives an error | A unit test reads the JSON form of each file of `InvokerFiles` and compares the model with the model of the file |
| A deep JSON body gives a deep recursion | The check applies the depth limit of the XML reader to the tree, before the structure check |
| The JSON form of an operation has the sample body, which no change uses | The merge ignores the field `body` of a request and of a response, the same as a change of the full invoker |
| A replace of the upload and a change occur at the same time | The 2 writes have the same condition on the revision number. 1 of them gets no match |
| A body holds credentials, and a log line or an error shows them | The response types and the log lines of `edit` show no value of a body, the same as the upload. A full-application test examines the log |
| A proxy changes the strong `ETag` into a weak `ETag`, for example `W/"8"` | Core compares strongly (RFC 9110), so `If-Match: W/"8"` gets 412. The reviewer decides if IVE-05 must name this case |
| The frontend cannot read `ETag` or send `If-Match` through CORS (cross-origin resource sharing) | The CORS configuration of core exposes `ETag` and permits `If-Match`, if core has a CORS configuration |
| The icon of an invoker has no storage at this time | The delete removes the invoker document. The icons feature adds the delete of the icon when it adds the icon storage |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 of the architecture document has the record of decisions 3 and 5 of this plan.
- Section 3.4 of the architecture document names the change and the delete in the blocks "Invoker storage", "Invoker check" and "REST API and WebSocket gateway".
- The writing guide has the technical name "strong `ETag`" in the group Data (2).
