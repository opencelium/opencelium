# Connectors

## User story
As an OpenCelium user, I want to make, read and list my connectors, so that my workflows can call an external system with my credentials.

## Context
An invoker describes an API, but it has no address and no credentials of 1 installation of that API. A connector gives these values to 1 invoker, and a later test and the workflows use them. The credentials are secrets, so no response shows them. Sections 3.4, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the connectors of the current tenant (decision 15). A session JWT is sufficient for each endpoint, without an RBAC role, except the make. The make needs the role `MEMBER` or `ADMIN`. An owner and a tenant have no limit for the number of connectors.

- Each connector is a tenant document of the collection `connectors`.
- The **connector key** is a text that core makes. It is unique in the tenant, does not change and gives no access.
- The **connector name** has 1 to 100 characters and no control character. It is unique for each owner, not case-sensitive. 2 requests at the same time do not give 2 connectors with 1 connector name.
- The **owner** is the OpenCelium user who made the connector. Without an ACL entry, only the owner and the tenant admin have an access level (decision 41). The connectors-access spec gives the ACL entries.
- The document holds the fields of the body, with a secret reference in place of each `protected` value. A value that is only 1 reference to a global variable is the exception (value rule 5). The document also holds the connector key, the owner, the ACL entries and the revision number (decisions 40 and 41).

**The make.** `POST /api/connectors` takes this body:

| Field | Value | Rule |
|---|---|---|
| `name` | The connector name | Necessary |
| `description` | A text | Optional, 1,000 characters or less |
| `invoker` | The invoker key | Necessary. The OpenCelium user has the access level `view` or higher on the invoker (invokers-access spec). |
| `timeoutSeconds` | The time limit of 1 request to the external system. Each connector has its own time limit. A node can have another one for its requests (workflows-run-retry spec). | Optional, a whole number from 1 to 300, default `30` |
| `tlsCertificateCheck` | `false` stops the check of the TLS certificate of the external system | Optional, default `true` |
| `limits` | The limits of the requests | Optional, see the connectors-limits spec |
| `values` | 1 text for each item of the invoker config, by item name | Optional, see the value rules |

The body has no other field.

**The value rules.** The items and their access come from the invoker format spec:

1. Each name in `values` is a `public` or a `protected` item of the invoker. A `private` item gets no value from the body: its text in the invoker gives the rule for its value (decision 38).
2. A value is a text with 1 character or more. Core keeps it as it is and replaces no placeholder in it. It can hold references to global variables, and the connectors-variables spec gives their rules. A `protected` value is not `****`.
3. A `public` item without a value gets the default value of the invoker, if the item has one. A later change of the invoker does not change it. A default value with a reference to a global variable is refused (connectors-variables spec).
4. Each required item has a value after rule 3.
5. Core keeps the value of a `protected` item in the secret storage of the tenant (decision 33). The document holds only a secret reference. A value that is only 1 reference to a secret global variable stays in the document as text (connectors-variables spec).
6. Core keeps the value of a `public` item in the document. It is not a secret.

The response to a make has the status code 201 and the form of a read. Core refuses a make and keeps nothing in these cases:

| Case | Status code |
|---|---|
| A field breaks a rule of the body table or of the value rules | 400 |
| The body is larger than 256 KB | 413 |
| The invoker key is unknown, or the OpenCelium user has no access level on the invoker | 404 |
| The owner has a connector with that connector name | 409 |

A 400 response has the problem-details form with the field `code` (decision 19). Its field `errors` names each field or item that breaks a rule (decision 23). No response to a make and no application log line holds a value of a `protected` item.

**The TLS certificate check.** A make with `tlsCertificateCheck` set to `false` writes 1 application log line. The line has the connector key, the connector name and the username of the owner.

**The read.** `GET /api/connectors/{key}` gives these fields:

1. `key`, `name`, `description` (or `null`), `invoker`, `timeoutSeconds`, `tlsCertificateCheck` and `limits` (or `null`).
2. `owner`: the username of the owner, or `null` when the owner is deleted.
3. `values`: each stored value of a `public` or `protected` item of the invoker, by item name. The value is `****` when the secret storage holds it, or when the invoker marks its item as `protected`. A stored text that is only 1 reference to a global variable is the exception. The read shows it as it is, because a reference is not a secret.
4. `missing`: the name of each required item of the invoker without a value, or an empty list.

The header `ETag` gives the revision number. A make gives the revision number 1, and its response also has the header `ETag`.

**The list.** `GET /api/connectors` gives the connectors that the OpenCelium user can see, without pages (connectors-access spec). A list entry has `key`, `name`, `description` (or `null`), `invoker` and `owner`. The order is by connector name, not case-sensitive, then by the username of the owner. An entry with `null` in `owner` comes last among the entries with the same connector name.

## Acceptance criteria

### The make

- **CON-01** Given a valid body, when an OpenCelium user makes a connector, then the status code must be 201.
  1. The response holds the read form with the new connector key.
  2. The OpenCelium user is the owner.
  3. A `public` item without a value has the invoker default.
- **CON-02** Given a `protected` item value, when core keeps a connector, then only the secret storage must hold it.
  1. The connector document holds a secret reference. Only a reference to a global variable stays as text.
  2. No response, error or application log line holds the value.
- **CON-03** Given a body that breaks a value rule, when an OpenCelium user makes a connector, then core must keep nothing.
  1. The status code is 400.
  2. The field `errors` names each item that breaks a rule.
  3. The secret storage holds no new value.
- **CON-04** Given an unknown invoker key, when an OpenCelium user makes a connector, then the status code must be 404.
  1. The response names the invoker key.
  2. An invoker without an access level gives the same response.
- **CON-05** Given a connector name in use, when its owner uses it again, then the status code must be 409.
  1. A connector name of another OpenCelium user does not count.
  2. The comparison is not case-sensitive.
  3. The secret storage holds no new value.
- **CON-06** Given `tlsCertificateCheck` as `false`, when an OpenCelium user makes a connector, then 1 application log line must name it.
  1. The line has the connector key and the username of the owner.
  2. A read gives `tlsCertificateCheck` as `false`.

### The read and the list

- **CON-07** Given a connector, when its owner reads it, then the response must hold the fields of the scope.
  1. The value of each `protected` item is `****`. Only a reference to a global variable stays as it is.
  2. The header `ETag` gives the revision number.
- **CON-08** Given no access to a connector, when an OpenCelium user reads it, then the status code must be 404.
  1. An unknown connector key gives the same response.
  2. The tenant admin gets the status code 200.
- **CON-09** Given 2 owners without shares, when 1 owner lists the connectors, then each list entry must belong to that owner.
  1. Each list entry has the fields of the scope.
  2. The order is by connector name, not case-sensitive.
  3. The field `owner` is `null` for a connector of a deleted owner.

## Out of scope
- The change and the delete of a connector, and the effect of a change or a delete of the invoker on its connectors (connectors-edit spec).
- The ACL entries of a connector and its access levels (connectors-access spec).
- The test of a connector, its status, and the effect of `timeoutSeconds` and `tlsCertificateCheck` on a request (connectors-test spec).
- The proxy of a connector (proxy spec).
- The rules and the effect of `limits` (connectors-limits spec).
- The values of the `private` items: the computed items and the step items (connectors-authentication spec).
- The icon of a connector.
- The move of connectors from an earlier OpenCelium version.
- The screens of the frontend.

## Decisions that apply
Decisions 6, 7, 11, 13, 14, 15, 16, 18, 19, 20, 22, 23, 24, 25, 33, 36, 37, 38, 40, 41 and 43.

The connector key and the connector name depend on the open decision on the indexes in the cloud mode. The field `tlsCertificateCheck` depends on the open decision on the encryption of a connection that carries a secret.

## Open questions
None.
