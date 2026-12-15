# Connectors: the plan

## Approach
The feature is the package `core.connector`, with the pattern of the invoker storage. A make has 4 steps:

1. It reads the items of the invoker through the API of the invokers (decision 1 below).
2. It examines the body and the value rules against these items.
3. It keeps each `protected` value as 1 secret of the tenant (decision 33).
4. It writes 1 tenant document of the `connectors` collection.

The document holds the `public` values, the secret IDs, the owner, an empty list of ACL entries and the revision number 1 (decisions 40, 41). The read and the list get the access level from the access control (decision 41). The read also takes the items of the current invoker, to mask the values and to find the items without a value. The read and the list decrypt no secret.

## Modules and packages
The document, its repository, the REST API and the secret IDs are parts of core only (decisions 16, 33). The engine gets the values of a connector from core only (connectors-test spec). 1 part goes to `common`: the reader of a placeholder in `common.invoker` gets the operation that gives a text without its escapes (decision 38). The connector descriptor of `common.connector` comes with the first code of `execution` that reads a connector.

The feature has 2 parts (design guide rule 12):

| Sub-package | Responsibility | API for the other part |
|---|---|---|
| `core.connector.store` | The make, the read and the list: the document, the repository, the indexes, the service, the controller and the body limit | None |
| `core.connector.values` | The value rules of a make, and the `values` and `missing` of a read, from the items of the invoker | 1 class, which the parts of connectors-edit and connectors-test also use |

The package `core.connector` holds no type for other features. The feature declaration names `auth`, `authz`, `config`, `tenant`, `user::username-lookup` and `invoker::connectors` (decision 36). The type of decision 1 is in a sub-package of `core.invoker`, because each feature that names `invoker` can use a type of the package itself.

The dependency goes from `core.connector` to `core.invoker`, never back. For the invoker-delete rule of connectors-edit, `core.invoker` declares a contract, and `core.connector` implements it (design guide rule 6).

The 2 deployment shapes have the same behaviour: the feature sends no request and dispatches no job.

## Decisions

1. **The items of an invoker for the connector feature.** How does `core.connector` get the items of an invoker? Options:
   - (a) 1 published type in a sub-package of `core.invoker`, with 2 operations. The first operation gives the items to an OpenCelium user with View. The second operation gives the name, the access and the required flag of each item, without an access level. A build rule limits the name `invoker::connectors` to `core.connector`.
   - (b) The same type, open to each feature.
   - (c) A copy of the items in the connector document at the make.

   Recommended: (a). The read must show the items of the current invoker (the read, items 3 and 4). Thus (c) gives a wrong `missing` after a change of the invoker. The second operation changes the clause of decision 41 on a resource without an access level, for the invoker of a connector only. The connectors-access spec accepts this disclosure for the connector read. Candidate for section 7 of the architecture document; the architect agent drafts the record.

2. **The order of the secret writes and the document write.** Which write comes first in a make? Options:
   - (a) Keep the secrets, then insert the document. When the insert fails, delete the new secrets.
   - (b) Insert the document without the `protected` values, keep the secrets, then add the secret references with 1 update.

   Recommended: (a). A read never shows a connector without its credentials, and a refused make deletes no document. With (b), the second write is a change for decision 40, so a make cannot give the revision number 1. Candidate for section 7, in 1 record with decision 3.

3. **1 secret for each `protected` value.** How many secrets does 1 connector keep? Options:
   - (a) 1 secret for each `protected` value.
   - (b) 1 secret with all `protected` values of the connector.

   Recommended: (a). Connectors-edit replaces 1 credential and keeps the other credentials. With (b), core must decrypt the kept credentials to write them again, but decision 13 permits a plaintext only at its use. Decisions 30 and 34 use the same form. Candidate for section 7, in 1 record with decision 2.

4. **Unknown fields in the body of a make.** What does core do with a field that is not in the body table? Options:
   - (a) Refuse the make with 400, and name each such field in `errors`.
   - (b) Ignore the field.

   Recommended: (a). With (b), a field with a wrong name, for example `timeoutSecond`, gets its default without a message. The connectors-edit spec also refuses another field with 400. The rule is behaviour that a tester sees, so spec.md gets it first. Until the tasks of the proxy spec, `proxy` is such a field.

## Interfaces and contracts

**Endpoints.** A session JWT is sufficient for each endpoint, without an RBAC role.

| Method | Path | Purpose | Access |
|---|---|---|---|
| `POST` | `/api/connectors` | Make 1 connector. The response is the read form with the header `ETag`. | View on the invoker |
| `GET` | `/api/connectors/{key}` | Read 1 connector, with the header `ETag` | View on the connector (decision 41) |
| `GET` | `/api/connectors` | List the connectors | The access condition of the list (decision 41) |

The code of each endpoint names its error codes (decision 43). The error responses have these more fields (decision 23):

- A 400 response has `errors`, with 1 entry for each field or item name and a fixed problem code. No entry holds a value of the body.
- The 404 response of an unknown invoker has the invoker key in `keys`, as for the invokers.
- A body that the JSON parser refuses gets 1 fixed error code. The response holds no text of the parser, because that text can quote a value.

**The stored form.** The `connectors` collection holds tenant documents on the tenant-document access (decisions 15, 16). The connector key is the document ID, a random value as for the invoker key. The fields `owner` and `acl` have the names of the stored form of the access control (decision 41). The list `values` holds 1 entry for each value: the item name, and a text or a secret ID. The secret owner is the tenant of the document. An item name is not a field name, because MongoDB reads `.` and `$` in a field name. No log line shows a value of the stored form.

**The indexes.** Core makes 2 indexes at the start, as for the invokers:

- A unique index on the tenant, the owner and the connector name in lower case without a locale.
- An index on the tenant and the IDs of the OpenCelium users in the ACL entries, for the list query.

The open decision on the indexes of a tenant collection in the cloud mode applies.

**The secrets.** The feature keeps each `protected` value through the secret provider SPI, with the current tenant as the owner (decisions 24, 33). It zeroes the bytes of the plaintext after the write.

**The invoker items.** The first operation of decision 1 also gives the default value of each `public` item, without its escapes.

**The log line.** A make with `tlsCertificateCheck` set to `false` writes 1 warning after the insert (CON-06). The warning has the connector key, the connector name and the username of the owner.

**Settings and properties.** The feature adds no runtime setting, no bootstrap property and no dependency. The body limit and the limits of the body table are values of the code from the spec (decision 13). The body limit applies to each endpoint of the feature, also to the endpoints of later parts.

## Test strategy

| Criterion | Test | What the test examines |
|---|---|---|
| CON-01 | Full application | The read form, the owner, the default of a `public` item, the escapes of the default |
| CON-02 | Full application | The stored document through the test MongoDB client: a secret ID and no plaintext. The captured output and each response hold no value. |
| CON-03 | Unit and full application | Unit tests of the part `values` for each value rule. A full-application test for the 400 response, its `errors`, and the count of the `tenant_secrets` documents. |
| CON-04 | Full application | An unknown invoker key, and the invoker of another OpenCelium user without a share, give the same response |
| CON-05 | Full application | Upper case and lower case, the connector name of another owner, 2 parallel makes, and the count of the `tenant_secrets` documents |
| CON-06 | Full application | The captured output has 1 warning with the connector key and the username |
| CON-07 | Full application | Each field of the read, `****`, and the strong `ETag` |
| CON-08 | Full application | Another OpenCelium user and an unknown connector key get the same 404. The tenant admin gets 200. |
| CON-09 | Full application | 2 owners, and the order of the connector names that differ only in upper case and lower case |

More tests:

- A unit test of the service: when the second secret write fails, core deletes the first secret and inserts no document (decision 2).
- A unit test in `common` for the text without its escapes.
- A slice test of the controller: the body limit (413), an unknown field (decision 4), and a body that the JSON parser refuses.
- The build rules: the feature boundary test limits `invoker::connectors` to `connector`.

The tests use `LocalMongo`, `@MongoIntegrationTest`, `SessionJwtFixture`, `UserFixture`, `InvokerRequests` and the output capture of Spring Boot. `InvokerFiles` gets 1 invoker with `public`, `protected` and `private` items, required flags and a default with an escape. `testsupport` gets 1 helper for the connector requests.

## Risks

| Risk | How the plan handles it |
|---|---|
| Core stops after a secret write and before the insert. | Accepted risk: a ciphertext without a reference stays. It gives no access, and no API reads it. After a delete of the DEK of the tenant, the live data cannot give its plaintext (decision 14). |
| An item name with `.` or `$` breaks a query or an update. | The item name is a value in an entry of `values`, never a field name. A test makes a connector with such an item name. |
| The JSON parser keeps a `protected` value in a Java text, which core cannot zero. | Accepted risk, as for the settings. No log line and no text of a record shows the value. Core zeroes the bytes of each secret write. |
| A parser message quotes a value of the body. | The response has 1 fixed error code and no text of the parser. A slice test examines it. |
| 2 parallel makes give 1 connector name. | The unique index refuses the second make. Core then deletes its new secrets (CON-05). |
| An invoker delete leaves a connector without its invoker, until connectors-edit refuses that delete. | The read gives an empty `values` and an empty `missing`, and no error. No release comes before connectors-edit. |
| An invoker of up to `invokers.max-size-mb` makes each read slow. | The service of decision 1 reads only the config of the invoker. |
| The second operation of decision 1 shows the item names of an invoker without an access level. | The build rule limits it to `core.connector`. The connectors-access spec accepts the disclosure for the connector read only. |
| A list without pages for a tenant with many connectors. | The list query takes only the fields of a list entry, and 1 query gives the usernames. The spec has no pages. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The security reviewer examined each task, because each task touches an endpoint, a stored document or a secret.
- The feature boundary test limits `invoker::connectors` to `connector`.
- Task 1 adds the records of decisions 1 to 3 to section 7, with a pointer in the note of decision 41. Section 3.4 gets the connector storage.
