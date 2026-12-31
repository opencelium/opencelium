# Connectors test

## User story
As an OpenCelium user, I want to test a connector, so that I know if its external system answers and accepts its credentials.

## Context
A wrong address or credential of a connector shows only when a workflow fails. Thus an OpenCelium user must test a connector before its use. Sections 3.3, 3.4, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the connectors of the current tenant (decision 15). A session JWT is sufficient, without an RBAC role. The test needs the access level `execute` on the connector and no access level on the invoker (connectors-access spec). Core examines the access before the connector, so 404 and 403 come before 409. It reads the sender from the database, so a locked or deleted OpenCelium user starts no test (connectors-access spec).

**The test.** `POST /api/connectors/{key}/test` sends the test operation of the invoker. In the 2 deployment shapes, core sends it itself. The request follows the test operation of the invoker-format spec:

1. Core replaces each placeholder with the value of its item. An item without a value gives an empty text.
2. The request has each header with a value, and each parameter and field with a default value.
3. `timeoutSeconds` limits the time of the request, its full response and the evaluation of the error conditions.
4. With `tlsCertificateCheck` set to `false`, core accepts each TLS certificate.
5. Core follows no redirect and sends no page request.
6. Core reads 10 MB or less of the response body. When an error condition or a step item reads the body, the limit is 2 MB. The limits are fixed values (assumption).
7. The full request has 1 MB or less: the URL, the headers and the body, also with the fixed text of the invoker (assumption). Each header counts 400 bytes besides its name and its value (assumption).

The body kind of the test operation gives the body of the request:

- JSON, also GraphQL: each field with a default value, at each depth. An object or an array is in the body when it is required or when it has a child value. An array has its indexed fields, then 1 element of its `items` when that element has a value. Core sends the GraphQL query as it is.
- XML: the root element, always, with each child element, attribute and text that has a value.
- Form and multipart: each top-level field with a default value. A field with the format `binary` is a file part. An object or an array is not in the body (assumption).
- Text or binary: an empty body with its media type.

**The result.** The response has the status code 200 and the result. Core keeps the result in the connector document. The read and each list entry of the connectors spec also show it in the field `test`:

| Field | Value |
|---|---|
| `status` | `not-tested`, `ok`, `auth-failed` or `down` |
| `testedAt` | The time of the test in ISO 8601 and UTC, or `null` |
| `reason` | A reason of the table below, or `null` |
| `statusCode` | The status code of the response, or `null` |

The connectors-authentication spec gives 2 more fields of the result, `step` and `message`.

The result is `ok` when the status code is in `2XX` and no error condition applies. In the other cases, the first row that applies gives the reason:

| Reason | Status | Cause |
|---|---|---|
| `incorrect-value` | `down` | A value has a character that a header cannot have, for example a line break, or a limit applies. The limits are 100 computed items in a sequence, 1,048,576 characters for all values of 1 request, and 1 MB for the full request. Core does not send the request. |
| `proxy` | `down` | Core cannot connect to the proxy, or the proxy refuses the request (proxy spec). |
| `no-connection` | `down` | Core cannot connect to the host, for example an unknown host name. |
| `tls` | `down` | The TLS connection fails, for example the TLS certificate check refuses the certificate. |
| `status-code` | `auth-failed` | The status code is 401 or 403. |
| `status-code` | `down` | Another status code outside `2XX`, also a redirect. |
| `timeout` | `down` | The full response, or the evaluation of the error conditions, does not end in `timeoutSeconds`. |
| `too-large` | `down` | The response body is larger than its limit. |
| `error-condition` | `down` | An error condition of the test operation applies. |

When the response gives a status code, the result holds it, also with the reason `timeout` or `too-large`.

The error conditions come from the response of the test operation for the status code: the same status code, else its range, else `default`. A `body.$` path reads only a JSON body. That body has a JSON media type in the header `Content-Type` and correct JSON. It has 1 MB or less and 1000 levels or less (assumption). For another body, no condition with a `body.$` path applies, also not `exists="false"`. A JSON `null` is no value. A function gives its result as the value. A `contains` without a path examines the full body of each kind.

1 evaluation of 1 path uses 128 MB of memory or less, and the parse of the body before it does not count (assumption). Core evaluates the conditions of tests at the same time only up to the number of processors. When core has 512 MB of memory or more, all evaluations together, also of runs, use half of it or less (execution-data spec). With less memory, 1 evaluation of a condition can use more than half (assumption). An evaluation can wait for free memory, and the wait counts in `timeoutSeconds`. When the JVM cannot measure the memory of an evaluation, no condition with a path applies, and core writes 1 warning to the log (assumption). A path whose evaluation fails or reaches the memory limit gives no result, for example `max()` of an empty array. The same applies to a filter that compares a value above its limits, and to a path that changes the response with `append()`. Then no condition on it applies, also not `exists="false"`.

**The limits of a filter.** A filter in a path compares only values in these fixed limits (assumption):

| Value | Limit |
|---|---|
| A number, also at the start of a text | 100 digits |
| A list whose elements the filter compares | 10,000 elements |
| A text in such a list that starts with `[` or `{` | 10,000 characters |
| A text in such a list that starts with `$` or `@` | 500 characters |
| A text that `contains` compares | 1,000,000 characters |
| A text that `contains` compares, with a path on the right side | 10,000 characters |

No response to a test and no application log line holds a value of a `protected` item, a header or a body.

A test result is not a change of the connector, so it keeps the revision number. The test has no header `If-Match`. When the connector, its invoker or the access of the sender changes during a test, core keeps no result of that test. The response still gives the result of that test. When a global variable of the connector gets a new value during a test, the read also shows `not-tested`. A lock of the sender does not stop a test that runs.

**The tests at the same time.** Each core instance does a maximum of 3 tests at the same time for each OpenCelium user. Another test of the same user waits. After 5 seconds it gets 503 with the code `tests-busy`. When 10 tests of the user wait, the next one gets this response immediately.

For all OpenCelium users together, each core instance does a maximum of 20 tests at the same time. The next one gets the same response immediately. Core then sends no request and keeps the stored result. Core examines these limits before the access. Other requests of the user do not wait for a test.

**A test without a request.** In these cases, core sends no request and keeps the stored result. The connectors-authentication spec gives the exception for `no-address`. The status code is 409, and the first row that applies gives the error code:

| Error code | Case |
|---|---|
| `no-test-operation` | The invoker has no test operation. |
| `global-variable-not-usable` | The connector owner cannot use a global variable of a value, or a value breaks another rule of a reference. The same applies when a connector with a secret global variable breaks protection rule 1 or 2 (connectors-variables spec). |
| `values-missing` | A required item has no value. The field `missing` names each such item. |
| `no-address` | The URL of a request of the test has no address. |
| `new-address` | The address of a request of the test is not an accepted address, or not an address of each secret global variable of the connector. The field `address` gives it. |

**The accepted addresses.** These rules give a kept credential no new address without an explicit acceptance:

1. An address is the scheme, the host and the port of a request URL. Without a port, the default port of the scheme applies. The text of an address is `scheme://host:port`, with the scheme and the host in lower case and always with the port. An example is `https://api.example.com:443`.
2. A URL has an address only with the scheme `http` or `https` and a host. A `protected` or `private` item in its scheme, host or port gives no address. A URL also has no address when a `protected` value changes its scheme, host or port, or makes the URL incorrect. Thus an address holds no secret. In a `public` value, each reference to a global variable gives the text of its value (connectors-variables spec). Each placeholder with a `public` value gives characters to the URL. When these characters are more than 10,485,760 in total, the URL has no address.
3. The accepted addresses of a connector are the addresses of each operation and each authentication step of its invoker. For them, the characters of rule 2 count for all URLs together: first the authentication steps, then the operations. The URL that goes above the limit and each next URL have no address.
4. Core sets them at the make. The change of the values (connectors-edit spec) sets them when its body has `"acceptAddresses": true`. A change of a global variable can also have this field. It then replaces an accepted address with the new one, but only in the connectors of the sender (connectors-variables spec). With a secret global variable, each accepted address must also be an address of that secret (connectors-variables spec).
5. The read also shows them in the field `addresses`. An invoker change keeps them, also when it marks an item of an address as `protected` or `private`, or removes it. The read then still shows that address, until a change of the values has `"acceptAddresses": true`. That change also accepts each new address of the invoker.

**The reset.** After each of these changes, the read shows the status `not-tested`:

- A change of the values, of `timeoutSeconds`, of `tlsCertificateCheck` (connectors-edit spec) or of `proxy` (proxy spec).
- A change of the invoker, also an upload with `replace=true`.
- A new value of a global variable that the connector uses (connectors-variables spec).

A change of the connector name, of the description, of `limits` (connectors-limits spec), of an ACL entry or of an icon keeps the result. A change of a global variable without the field `value` also keeps the result.

## Acceptance criteria

### The result

- **COT-01** Given a `2XX` status code, when an OpenCelium user tests a connector, then the result must be `ok`.
  1. The response holds `status`, `testedAt` and `statusCode`.
  2. The read and the list show the result.
  3. The connector keeps its revision number.
- **COT-02** Given the status code 401 or 403, when an OpenCelium user tests a connector, then the result must be `auth-failed`.
  1. The reason is `status-code`, with the status code.
  2. No response or application log line holds a `protected` value, a header or a body.
- **COT-03** Given another error response, when an OpenCelium user tests a connector, then the result must be `down`.
  1. A status code outside `2XX`, also a redirect, gives the reason `status-code`.
  2. An error condition of the test operation gives the reason `error-condition`.
- **COT-04** Given no full response in `timeoutSeconds`, when a connector test runs, then the result must be `down` with `timeout`.
  1. An unknown host name gives `no-connection`.
  2. A response body larger than 10 MB gives `too-large`. When an error condition reads the body, the limit is 2 MB.
  3. A value that a header cannot have gives `incorrect-value`, and core does not send that request.
  4. A request larger than 1 MB also gives `incorrect-value`, and core does not send it.
- **COT-05** Given a TLS certificate that the trust store refuses, when a connector test runs, then the reason must be `tls`.
  1. With `tlsCertificateCheck` as `false`, the same test gives `ok`.

### A test without a request

- **COT-06** Given an invoker without a test operation, when a connector test runs, then the status code must be 409.
  1. The other cases of the table also give 409.
  2. The error code names the case.
  3. Core sends no request and keeps the stored result.
- **COT-07** Given an invoker change with a new address, when a connector test runs, then the error code must be `new-address`.
  1. Core sends no request.
  2. `acceptAddresses` of the owner permits the test.
  3. A new `public` value without `acceptAddresses` also counts.
  4. The read shows the accepted addresses.

### The status

- **COT-08** Given a stored result, when the values, `timeoutSeconds`, `tlsCertificateCheck` or the invoker change, then the read must show `not-tested`.
  1. A change of the connector name or of the description keeps the result.

### The access

- **COT-09** Given the access level `view`, when an OpenCelium user tests a connector, then the status code must be 403.
  1. Without access, the status code is 404, the same as for an unknown connector key.
  2. `execute` without access to the invoker gives 200.
  3. The tenant admin gets 200.
  4. After a lock, the owner gets 403. Core sends no request and keeps the stored result.

### The tests at the same time

- **COT-10** Given 3 tests of an OpenCelium user that run, when another test waits 5 seconds, then it must get 503.
  1. The code is `tests-busy`. Core sends no request and keeps the stored result.
  2. When 1 of the 3 tests ends in time, the other test starts.
  3. A test of another OpenCelium user does not wait.
  4. A change of a connector by the same user does not wait.
  5. With 20 tests that run in a core instance, the next test of another OpenCelium user gets 503 immediately.

## Out of scope
- The authentication steps and the values of the `private` items (connectors-authentication spec).
- A limit for the addresses that a test request can reach, for example a private IP address in the cloud mode.
- A test request from a worker in the distributed shape.
- A test of more than 1 connector in 1 request, a test before the make, and a test of another operation.
- A test at fixed times without an OpenCelium user, and a message for a new status.
- A limit for the tests of 1 tenant.
- The execution quota. A connector test is not an execution of a workflow (assumption).
- The screens of the frontend.

## Decisions that apply
Decisions 3, 7, 13, 14, 15, 16, 19, 22, 23, 24, 30, 31, 33, 36, 37, 38, 39, 40, 41 and 43.

A new decision is necessary for the stored result, because it changes a clause of decision 40. The accepted addresses need clauses in the new decision on the kept credential of a connector (connectors-edit spec).

The feature closes a part of the open decision on the ACL detailed design. It gives the use of a connector with `execute`, without an access level on the invoker. It depends on the open decision on the encryption of a connection that carries a secret. No decision limits the addresses that a request of a connector can reach. The architect agent drafts the entry for the open decisions.

## Open questions
1. Must core refuse a test request without TLS when it carries a kept credential? Assumption until the answer comes: no. The scheme is a part of the address, so each `http` address is an accepted address (assumption).
2. Must a change of the invoker stop the test until the owner accepts again? An OpenCelium user with Edit on the invoker can change the path, the headers or the body of the test operation. The next test then sends the kept credential to another place on an accepted address. Assumption until the answer comes: no. The accepted addresses limit only the scheme, the host and the port (assumption).
3. Must a form or multipart body of the test request have a required object or array? The invoker format gives no form for a nested value in these bodies. Assumption until the answer comes: no. Core sends only the top-level fields (assumption).
