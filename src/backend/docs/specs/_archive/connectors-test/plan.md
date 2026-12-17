# Connectors test: the plan

## Approach
The test endpoint is a new part of the connector feature. It examines the access and the cases of COT-06. Then it reads the public values and gives the test operation, the values and the accepted addresses to the Request Builder of `execution`. The Request Builder prepares the request and compares its address with the accepted addresses before the send. An address holds no secret, so core reads the secrets only after this comparison. The request client of `execution` sends the request with the limits of the connector and gives the reason and the status code. Core keeps the result in the connector document with 1 conditional write that keeps the revision number. The result holds the revision number of the invoker. The connector changes of the reset remove the result.

## Modules and packages

| Package | Module | Content |
|---|---|---|
| `execution.request` | execution | The Request Builder: it makes the request of 1 operation from the values of a connector, and it gives its address, no address or a new address. The request client: it sends 1 prepared request with the limits of 1 request and gives the outcome. |
| `execution.path` | execution | The evaluation of a path against a response, for the error conditions. The block already parses each path (decision 37). |
| `core.connector.test` | core | The test endpoint, the order of its checks, the read of the secrets after the address comparison, the status of the result, and the calls of `execution` for the test. |
| `core.connector.values` | core | The accepted addresses of a make and of a change of the values, from the Request Builder, and the kept-credential rule for `acceptAddresses`. |
| `core.connector.edit` | core | The field `acceptAddresses`. |
| `core.connector.store` | core | The stored result and the accepted addresses, the conditional write of the result, the reset in the writes of a change, and the field `test` of the read and the list. |
| `common.invoker` | common | The body kind of a media type. The check of core and the Request Builder use the same rule. |
| `core.invoker.items` | core | The published operations of `invoker::connectors` for the test and the addresses (plan decision 5). |

The Request Builder is a block of `execution` (section 3.3), because the engine on a worker uses it (decisions 3, 9). It is not in `common`, because it uses Spring RestClient and the path dialect (decision 37). The comparison with the accepted addresses is in the Request Builder, so an execution on a worker can use the same rule. Core only gives the 409 response.

The Request Builder replaces each placeholder with the value of its item. This closes a part of the open decision on the placeholder and OCEL. Candidate for section 7 of the architecture document.

The test runs in core in the 2 deployment shapes, without a transport.

The part `test` uses `store` and `values` (design guide rule 12).

## Decisions

1. **The reset after an invoker change.** How does the read show `not-tested` after a change of the invoker (COT-08)? Options:
   - (a) The result holds the revision number of the invoker at the start of the test. Each read and each list compare it with the revision number of the invoker at that time.
   - (b) The invoker feature declares a contract. The connector feature then removes the result of each connector of that invoker.
   - (c) The same removal through an application event.

   Recommended: (a), because each change of the content of an invoker adds 1 to its revision number (decision 40). It writes no connector of another owner, and a stop of core loses no event. The cost: the body of a read can change without a new `ETag`, as the fingerprint of an icon does (decision 42). An invoker change also removes no connector session, so the connectors-authentication plan needs the same comparison. Candidate for section 7 of the architecture document.

2. **The HTTP client.** Spring RestClient is the API (section 3.3). Which HTTP client sends the request under it? Options:
   - (a) The HTTP client of the JDK, 1 client for each test, as the OIDC client.
   - (b) Apache HttpClient 5, a new dependency.

   Recommended: (a), because it adds no dependency. Each client gets its own limits and TLS context. The proxy authentication in a tunnel (see Risks) goes to the plan of the proxy spec, which can change this decision.

3. **The place of the address check.** Where does core examine the address of a test request? Options:
   - (a) The Request Builder prepares each request of the test and compares its address with the accepted addresses, before the first send.
   - (b) Core calculates the addresses from the URL texts of the invoker.

   Recommended: (a), because 1 building block makes the URL that it examines and the URL that the request client uses. Thus a kept credential goes to no address that core did not examine. The accepted addresses extend the kept-credential rule (decision 46) to a change of the invoker. Candidate for section 7 of the architecture document.

4. **A body that is not JSON.** How does a `body.$` path read an XML body or a text body? Options:
   - (a) Such a path finds no value, so a condition with `exists` or `equals` on it does not apply.
   - (b) The evaluation reads an XML body into the JSON form of the invoker format.
   - (c) Such a condition always applies.

   Recommended: (a), because an XML reader is a building block of the engine with its own array rules. A `contains` without a path examines the full body of each kind. The rule is in spec.md, "The result".

5. **The invoker read of the test.** The OpenCelium user with `execute` can have no access level on the invoker (COT-09). Which part of the invoker does the published operation give? Options:
   - (a) The invoker model and its revision number.
   - (b) Only the test operation, the authentication steps, the items and the revision number.

   Recommended: (b), because the test uses no other operation (design guide rule 4). The make reads the full invoker model with View, for the accepted addresses. A node of a workflow gets its own read in its feature. The build limits the name to the connector feature (decision 44). Without an access level on the invoker, the sender gets only these facts about it:
   - the invoker key and the item names (decision 44)
   - if the invoker has a test operation
   - the address of each request of the connector
   - a change of the invoker, through `not-tested`

   Candidate for section 7 of the architecture document. It changes clauses of decisions 41 and 44 on an invoker without an access level.

## Interfaces and contracts

**Endpoints.**

| Method and path | Purpose | Permission |
|---|---|---|
| `POST /api/connectors/{key}/test` | Run the connector test and give the result | Session JWT, the access level `execute` on the connector (decision 48) |

The changed endpoints:

- `POST /api/connectors` (the make) sets the accepted addresses.
- `GET /api/connectors/{key}` gives `test` and `addresses`. `GET /api/connectors` gives `test` in each list entry.
- `PATCH /api/connectors/{key}/values` accepts `acceptAddresses`. The kept-credential rule applies to it (decision 46, which the new record extends).
- The 2 change endpoints remove the result for the changes of the reset.

The code names the error codes (decision 43). `missing` and `address` are more fields of decision 23.

**The stored form.** The connector document gets the field `addresses`, a list of texts. It gets the field `test`, with the 4 fields of the spec and the invoker revision number. The test write is 1 conditional update. Its condition has the connector key, the access condition and the revision number of the start of the test (decisions 40, 41). It keeps the revision number.

**Published types.** `invoker::connectors` gets 2 operations without an access level:

- the test operation, the authentication steps, the items and the revision number of 1 invoker
- the revision numbers for a list of invoker keys

The operation with View also gives the invoker model, for the addresses of a make and of a change of the values. The build limit to the connector feature stays (decision 44).

**The types of `execution`.**

- the prepared request with its address, no address or a new address
- the limits of 1 request: the time limit, the TLS switch and the size limit of the response body
- the outcome: the reason and the status code
- the evaluation of a path against a response

`core.connector.test` gives the status from the reason, because an authentication step gives other statuses. No SPI changes, and the transport does not change.

**Settings and properties.** None. Core gives the limit of 10 MB, a fixed value (decision 13). The limit of an execution stays open. The feature adds 1 test dependency, WireMock (see Test strategy).

## Test strategy

| Criterion | Unit tests | Full-application tests (MongoDB) |
|---|---|---|
| COT-01 | A `2XX` status code | The stored result, the read, the list and the revision number |
| COT-02 | 401 and 403 | No value, header or body in a response or a log line |
| COT-03 | Other status codes, a redirect, each kind of error condition | An error condition |
| COT-04 | A server that stops its response, a body larger than 10 MB, an unknown host | `timeout` |
| COT-05 | A self-signed TLS certificate, with and without the check | The same through the endpoint |
| COT-06 | The address rule: the default port, an item in the host, a new address | Each case, no request, the stored result kept |
| COT-07 | — | An invoker change, a new `public` value, `acceptAddresses` |
| COT-08 | — | Each change of the reset, the name and the description |
| COT-09 | — | `view`, no access, `execute` without the invoker, the tenant admin |

The tests of the request client and the full-application tests start WireMock in the test, on the loopback address. A mock gives no real time limit, so this is an exception to the mock rule of section 6.8, for the request client only. WireMock also gives HTTPS with a self-signed TLS certificate, so the test resources hold no key store. Its standalone jar has its own Jetty, and its version is pinned, because the Spring Boot BOM does not set it. The proxy feature tests the reason `proxy`.

The fakes and fixtures:

- WireMock as the external system, with its record of each request
- `InvokerFiles` with an invoker with a test operation
- `ConnectorRequests` with the test request
- `SessionJwtFixture`, `UserFixture` and `MutableClock` for `testedAt`

## Risks

| Risk | How the plan handles it |
|---|---|
| A test holds 1 of the 200 threads of Tomcat for up to 300 s. | The design accepts this risk. A limit of the tests is out of scope. |
| A test keeps a response body of up to 10 MB in memory for its error conditions. | The request client keeps the body only when the response for the status code has a condition that reads the body. It counts each other body and keeps no byte of it. |
| A path of an uploaded invoker, for example with deep scans or a filter, can use much memory and CPU time on a large body. | 1 evaluation has a memory limit, and a pool of platform threads, 1 for each processor and at most half of the heap, runs the evaluations (spec "The result"). A virtual thread gives no measure of its memory. The time limit of the test also ends the evaluation. 1 user can keep the pool busy up to `timeoutSeconds`. Then other tests, also the tests of other tenants, wait or give `timeout`. |
| A `protected` value is a Java text, and core cannot zero a text (design guide rule 8). | Core zeroes the secret bytes after the decode. The prepared request shows no content in its text form. The reviewer accepts the text as an exception. |
| An exception can show the URL with a value. | The request client changes each failure of the connection into a reason. Another failure gives the status code 500. No log line and no response holds the text of the exception (COT-02). |
| The TLS switch changes the check of other clients. | The TLS context belongs to 1 client. |
| The time limit of the JDK client can stop at the response headers. | The request client applies its own limit to the full response (COT-04 unit test). |
| The JDK client refuses some headers, for example `host`. | The Request Builder leaves them out, because the client sets them (assumption). |
| The HTTP client of the JDK refuses basic authentication on a proxy tunnel. | The proxy plan decides it. Plan decision 2 can then change. |
| A deep JSON body can overflow the stack of the JSON reader. | A depth limit applies. A deeper body counts as not JSON (plan decision 4). |
| An OpenCelium user can probe the hosts and ports that core reaches. | The open decision on these addresses must close before the cloud mode offers the test. The response gives no body. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Section 6.8 names the exception of the request client.
- The architecture document and the writing guide are updated when the plan changes them.
- The architecture document has the 2 records of plan decisions 1, 3 and 5, and the open decisions name what this feature closes. The writing guide has "request client" and "prepared request".
