# Connectors edit

## User story
As an OpenCelium user, I want to change and delete my connectors, so that I can correct an address or a credential without a new connector.

## Context
The connectors spec gives the make, the read and the list of a connector. An owner must also change a connector, for example a new API token, and delete it. A connector also depends on its invoker, which its owner can change or delete. Sections 3.4, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the connectors of the current tenant (decision 15). A session JWT is sufficient for each endpoint, without an RBAC role. The connector key, the read and the value rules follow the connectors spec.

**The change of the fields.** `PATCH /api/connectors/{key}` changes only the fields of the body:

1. The body can have `name`, `description` and `timeoutSeconds`, with the rules of the connectors spec. It can also have `limits`, with the rules of the connectors-limits spec.
2. `null` removes the description or the limits. For `timeoutSeconds`, `null` gives the default.
3. Another field, for example `invoker`, `values` or `tlsCertificateCheck`, gets the status code 400. The invoker of a connector does not change.

**The change of the values.** `PATCH /api/connectors/{key}/values` takes the optional fields `values`, `tlsCertificateCheck`, `acceptAddresses` (connectors-test spec) and `proxy` (proxy spec). The rules of a kept credential apply to them:

1. In `values`, a text replaces the value of that item. `null` removes it.
2. Each item that the body does not name keeps its value.
3. After the change, the value rules of the connectors spec apply to all values.
4. A value in the secret storage stays in the secret storage. The value of an item that the invoker marks as `protected` moves into it. A text that is only 1 reference to a secret global variable stays in the connector document. A new text follows the access of its item. For a value in the secret storage, the text `****` gets the status code 400, also when the invoker marks its item as `public`.
5. Core deletes each replaced or removed `protected` value from the secret storage. It also removes each value of an item that the invoker does not accept.
6. A change of the values needs the access level `view` on the invoker, the same as a make. Without it, the status code is 404.
7. For `tlsCertificateCheck`, `null` gives the default. A change to `false` writes the application log line of the connectors spec. The line also has the username of the sender.

**A kept credential.** A kept credential is a value in the secret storage, or a value of an item that the invoker marks as `protected`. A reference to a global variable in such an item is also a kept credential (connectors-variables spec). These rules apply to a change by an OpenCelium user who is not the owner, for example the tenant admin:

1. A change of a value must give each kept credential again, as a text or `null`. For an item that the invoker marks as `public`, core compares the values exactly. Core does not read a secret, so each other value of the body counts as a change.
2. A default value that the change takes from the invoker also counts.
3. A change of `tlsCertificateCheck` to `false` must also give each kept credential again.
4. A change that gives a new accepted address (connectors-test spec) must also give each kept credential again.
5. A change of the proxy to `inherit` or `own`, or a new proxy URL (proxy spec), must also give each kept credential again.

The owner controls the credentials, so the owner gives none again. Thus a change by another OpenCelium user gives a kept credential no new address and no connection without the TLS certificate check. The users-delete spec gives the exception for a moved connector.

**The revision number.** The 2 change endpoints follow decision 40, with the header `If-Match`. A change without `If-Match`, or with `*`, gets the status code 428. An old revision number gets 412.

The response to a change has the status code 200, the form of a read and the header `ETag`. Core refuses a change and keeps nothing in the cases of the connectors spec: 400, 413 and 409 for a connector name in use.

**The delete.**

- `DELETE /api/connectors/{key}` deletes 1 connector.
- `POST /api/connectors/delete` takes the body `{"keys": ["6f1c2a", "9b3e07"]}` with 1 to 100 connector keys. Another body gets the status code 400.
- A connector key that the body names 2 times counts 1 time.
- Core examines each connector key of the body before the delete. An unknown connector key gets the status code 404 that names it, and core deletes nothing.
- The response to a delete has the status code 204. Core also deletes each `protected` value, the proxy password and the connector session (connectors-authentication spec) from the secret storage.

**The invoker of a connector.**

- Core does not delete an invoker that a connector uses. The status code is 409, with the error code `invoker-in-use`. The response names each invoker key in use, but no connector, because the connector can belong to another OpenCelium user.
- Core examines the access to the invoker first (invokers-access spec). Thus the status codes 404 and 403 come before 409.
- An invoker change, also an upload with `replace=true`, changes no connector value. The read of the connectors spec shows `values` and `missing` by the invoker as core keeps it.

**The access.** The owner and the tenant admin can change and delete a connector (decision 41). The connectors-access spec gives the access of the other OpenCelium users.

## Acceptance criteria

### The change of the fields

- **COE-01** Given a connector, when its owner sends a `PATCH` request, then core must change only the fields of the body.
  1. The response holds the read form and the next revision number.
  2. `invoker`, `values` or `tlsCertificateCheck` in the body gives 400.
- **COE-02** Given a connector name in use, when another connector gets it, then the status code must be 409.
  1. Only the connectors of the same owner count.
  2. The comparison is not case-sensitive.
  3. A change of only the case of the same connector name is permitted.

### The change of the values

- **COE-03** Given a connector, when its owner changes its values, then core must change only the items of the body.
  1. Core deletes each replaced or removed secret.
  2. A broken value rule gives 400, and core keeps nothing.
  3. Without `view` on the invoker, it gives 404.
- **COE-04** Given a kept credential, when the tenant admin changes a value, then the change must give each kept credential.
  1. Without it, core keeps nothing and gives 400.
  2. An invoker default, new accepted addresses and `tlsCertificateCheck` as `false` also count.
  3. The owner gives no kept credential again.

### The revision number

- **COE-05** Given a change with an old revision number, when core gets it, then the status code must be 412.
  1. Core keeps nothing of the change.
  2. A change without `If-Match`, or with `*`, gets the status code 428.

### The delete

- **COE-06** Given connectors of an owner, when the owner deletes them, then the status code must be 204.
  1. A read of a deleted connector gives 404.
  2. The secret storage holds no value of a deleted connector.
  3. An unknown key in a list gives 404 and deletes nothing.

### The invoker

- **COE-07** Given an invoker that a connector uses, when its owner deletes it, then the status code must be 409.
  1. Core deletes nothing, also of a list.
  2. The response names the invoker key and no connector.
- **COE-08** Given a new required item in the invoker, when the owner reads a connector, then `missing` must name that item.
  1. Each value of the secret storage or of a `protected` item is `****`. Only a stored reference to a global variable stays as it is.
  2. `values` shows no value of a removed item.

### The access

- **COE-09** Given no access to a connector, when an OpenCelium user changes or deletes it, then core must refuse it.
  1. The status code is 404, the same as for an unknown connector key.
  2. Core changes and deletes nothing.
  3. The tenant admin can change and delete each connector.

## Out of scope
- The history of the changes and a copy of a deleted connector.
- The ACL entries of a connector and its access levels (connectors-access spec).
- The effect of a change of the invoker on the address of a kept credential, for example a new URL of an operation (connectors-test spec).
- The use of a connector when its owner has no access level on the invoker (connectors-test spec).
- The delete of a connector that a workflow uses (workflow specs).
- A list of the connectors that block the delete of an invoker.
- The icon of a connector.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 11, 13, 14, 15, 16, 18, 19, 20, 22, 23, 24, 25, 33, 36, 37, 38, 40, 41 and 43.

The connector name depends on the open decision on the indexes in the cloud mode. The field `tlsCertificateCheck` depends on the open decision on the encryption of a connection that carries a secret.

A new decision is necessary for the kept credential of a connector. The architect agent drafts it.

## Open questions
1. Must a delete examine the revision number? Assumption until the answer comes: no, a delete examines no header `If-Match`, the same as for an invoker (assumption).
