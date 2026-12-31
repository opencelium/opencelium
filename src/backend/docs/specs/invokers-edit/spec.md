# Invokers edit

## User story
As an OpenCelium user, I want to make, change and delete my invokers without an invoker file, so that I can write and correct an invoker on a screen.

## Context
The invokers spec gives the upload, the list, the read and the download of an invoker. An owner must also change 1 part of an invoker, for example 1 operation, without an upload. An owner must also make a new invoker or a copy of an invoker without a file. 2 HTTP clients with the same invoker must not lose a change without a message. Sections 3.4, 6.3, 6.4 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the invokers of the current tenant (decision 15). The invoker key, the owner and the JSON form follow the invokers spec and the invoker-format spec.

**The changes.** A **change** is a request to 1 of these 3 endpoints:

| Endpoint | Body | What changes |
|---|---|---|
| `PUT /api/invokers/{key}` | The JSON form of the invoker | The full invoker |
| `PUT /api/invokers/{key}/operations/{id}` | The JSON form of 1 operation | Only that operation |
| `PATCH /api/invokers/{key}` | Some of these parts: the name, the description, the hint, the license text and the tags | Only the parts of the body |

- A change of the full invoker does not use the fields `key`, `owner` and `icon`. It also does not use the field `body` of each request, which core makes from the field defaults. Thus the response of `GET /api/invokers/{key}` can go back as the body.
- Only a change of the full invoker or an upload adds an operation, removes an operation or changes its ID.
- The items of `config`, the authentication and the refusal rules change only through these 2 paths, because they apply to many operations.
- In a `PATCH` body, `null` removes an optional part. The tags of the body replace all the tags.
- The response to a change has the status code 200. It holds the JSON form of the invoker, or of the operation for a change of 1 operation.

**The make.** A **make** is a request `POST /api/invokers` with the media type `application/json`. Its body is the JSON form of an invoker. The upload of the invokers spec keeps the other media types.

- An OpenCelium user with the role `MEMBER` or `ADMIN` can send a make, the same as an upload.
- Core makes a new invoker with a new invoker key. The sender is the owner. The invoker has no ACL entries and no icon.
- Core does not use the fields `key`, `owner`, `icon` and the field `body` of each request. A change of the full invoker has the same rule. Thus the response of `GET /api/invokers/{key}` with a new name gives a copy of an invoker.
- The make gets the check of a change, the limit `invokers.max-size-mb` of a change, and the status code 409 for a name in use. Core adds no number to the name at a make.
- The response has the status code 201 and the JSON form of the invoker with the field `key`. The header `Location` gives the path of the new invoker, and the header `ETag` gives `"1"`.

**The revision number.** Each invoker has a **revision number**:

1. An upload of a new invoker and a make give the revision number 1.
2. An upload with `replace=true` and each change add 1. The upload examines no header `If-Match`.
3. `GET /api/invokers/{key}` and the response to each change give the revision number in the header `ETag`, for example `ETag: "8"`.
4. Each change must have the header `If-Match` with the revision number that the HTTP client read, for example `If-Match: "7"`.
5. Core keeps a change only when the stored invoker has that revision number. Of 2 changes with the same revision number, core keeps only 1.

```text
HTTP client 1: GET                  → ETag: "7"
HTTP client 2: GET                  → ETag: "7"
HTTP client 1: PUT  If-Match: "7"   → 200, ETag: "8"
HTTP client 2: PUT  If-Match: "7"   → 412, core keeps nothing
```

**The check of a change.** The invoker that results from a change gets the same check as an invoker file at the upload. The error response has the problem-details form with the field `code` (decision 19). Its field `errors` lists the errors in the form of the check result (decision 23). In place of a line number and an element path, an error has the JSONPath of the part in the full invoker:

```json
{ "code": "...", "errors": [ { "path": "$.operations[1].request.headers[0]", "code": "...", "message": "..." } ] }
```

A change gets the status code 409 when the new invoker name is the name of another invoker of the owner. Core adds no number to the name at a change.

**The limit `invokers.max-size-mb`.** This installation setting gives the largest size of 1 invoker (settings-and-secrets spec):

| Setting key | Value | Default | Rule for a valid value |
|---|---|---|---|
| `invokers.max-size-mb` | The largest size of 1 invoker in MB | `10` | A number from 1 to 12 |

- The invokers spec, the invoker-format spec and the invokers-legacy-format spec apply the limit to the XML form of 1 invoker.
- A change with a body larger than the limit gets the status code 413.
- A change that gives an XML form larger than the limit gets the status code 400. The upload has the same limit.
- The largest valid value keeps the fields of 1 invoker in 1 MongoDB document.
- The JSON form is larger than the XML form. Thus a change of the full invoker can get 413 when a change of 1 operation gets 200.

**The delete.**

- `DELETE /api/invokers/{key}` deletes 1 invoker.
- `POST /api/invokers/delete` takes the body `{"keys": ["6f1c2a", "9b3e07"]}` with 1 to 100 invoker keys. Another body gets the status code 400. An invoker key that the body names 2 times counts 1 time.
- Core examines each invoker key of the body before the delete. With an unknown invoker key, core deletes nothing.
- The response to a delete has the status code 204. Core keeps no copy of a deleted invoker.
- A delete also deletes the icon of the invoker (icons spec).
- Core does not delete an invoker that a connector uses (connectors-edit spec).

**The access.** The invokers-access spec gives who changes and deletes an invoker. An unknown invoker key gets the status code 404.

## Acceptance criteria

### The changes

- **IVE-01** Given an invoker, when its owner changes the full invoker, then core must keep the JSON form of the body.
  1. The response holds the JSON form and the next revision number.
  2. Core does not use `key`, `owner`, `icon` and the `body` of each request.
- **IVE-02** Given an invoker, when its owner changes 1 operation, then core must replace only that operation.
  1. Another ID in the body gives the status code 400.
  2. An unknown operation ID gives the status code 404.
- **IVE-03** Given an invoker, when its owner sends a `PATCH` request, then core must change only the parts of the body.
  1. `null` removes an optional part.
  2. `null` for the name gives the status code 400.
  3. Another field, for example `operations`, gives the status code 400.

### The revision number

- **IVE-04** Given a new invoker, when its owner reads it, then the header `ETag` must give the revision number 1.
  1. Each upload with `replace=true` adds 1, without `If-Match`.
  2. Each change adds 1.
- **IVE-05** Given a change with an old revision number, when core gets it, then the status code must be 412.
  1. Core keeps nothing of the change.
  2. A change without `If-Match`, or with `*`, gets the status code 428.

### The check

- **IVE-06** Given a change that breaks the check, when core gets it, then the response must have the status code 400.
  1. The response lists each error with its JSONPath and without a line number.
  2. Core keeps nothing.
  3. The limit `invokers.max-size-mb` gives the status codes of the scope.
- **IVE-07** Given a name in use, when a change gives it to another invoker, then the status code must be 409.
  1. The comparison is not case-sensitive.
  2. A change of only the upper case and lower case of the same name is permitted.

### The delete

- **IVE-08** Given invokers of an owner, when the owner deletes them, then the status code must be 204.
  1. Each read of a deleted invoker gives the status code 404.
  2. An unknown invoker key in a list gives the status code 404 that names it. Core deletes nothing.

### The access

- **IVE-09** Given an invoker, when an OpenCelium user without access changes or deletes it, then the status code must be 404.
  1. The response is the same as for an unknown invoker key.
  2. Core changes and deletes nothing.

### The make

- **IVE-10** Given a make with a valid JSON form, when core gets it, then core must keep a new invoker.
  1. The response has the status code 201, the new invoker key and the revision number 1.
  2. The sender is the owner. The invoker has no ACL entries and no icon.
  3. Core does not use `key`, `owner`, `icon` and the `body` of each request.
  4. A name in use gives the status code 409. A check error gives 400. Core then keeps nothing.

## Out of scope
- The history of the changes, a copy of a deleted invoker, a return to an older state and a comparison of 2 states.
- A change of the XML text of an invoker.
- A `PATCH` request for other parts than the parts of the scope.
- The ACL entries of an invoker and the share of an invoker (invokers-access spec).
- The effect of a change or a delete on the connectors of the invoker, for example a delete of an invoker that a connector uses. The connectors-edit spec gives it.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 11, 13, 15, 16, 18, 19, 20, 22, 23, 24 and 25 of the architecture document.

The invoker key, the owner and the invoker name depend on the new decision of the invokers spec. The invoker name also depends on the open decision on the indexes in the cloud mode.

A new decision is necessary for the revision number. The architect agent drafts it.

## Open questions
1. Which RBAC role do the endpoints of this feature need? The make needs the role `MEMBER` or `ADMIN`. Assumption until the answer comes: each other endpoint needs none, and a session JWT is sufficient (assumption).
2. Must a delete examine the revision number? Assumption until the answer comes: no, a delete examines no header `If-Match` (assumption).
