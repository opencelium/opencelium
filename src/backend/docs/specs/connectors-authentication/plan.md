# Connectors authentication: the plan

## Approach
A new block of `execution` runs the authentication steps of 1 request. It finds the steps that the request needs and sends them in the order of the step references. It gives the values of the step items to the Request Builder, and it repeats the request 1 time after the status code 401. The block asks a contract for the kept values. Core implements that contract with the connector session in the connector document and the secret storage of the tenant. The connector test calls the block in place of 1 send. It makes the status, the step, the message and the list `steps` from the outcome of each request. The changes that remove the test result also remove the connector session.

## Modules and packages

| Package | Module | Content |
|---|---|---|
| `common.connector` | common | The contract of the kept values (plan decision 1). |
| `execution.authentication` | execution | The run of the authentication steps of 1 request, with the repeat after 401. |
| `execution.request` | execution | The values of the private items in the Request Builder, and the texts of the step references from the request client. |
| `core.connector.session` | core | The implementation of the contract of the kept values, with the lock of plan decision 3. |
| `core.connector.test` | core | The call of the run, the status, the step, the messages and the list `steps`. |
| `core.connector.store` | core | The stored connector session with its write and its removal, the field `session` of the read, and the 2 new fields of the stored result. |
| `core.connector.shared` | core | The read form of the connector session. |
| `core.tenant` | core | The find-and-modify of 1 tenant document. It gives the document before the change, so a change of the reset deletes the secrets of the removed connector session. |

The run is in `execution`, because the engine must send the same authentication steps (decisions 3, 9). It uses the Request Builder, so it is not in `common`. The contract needs only item names, texts and times, so it goes into the lower module (section 3.1). The step reference reader stays in `execution.path` (decision 38).

The run gets the contract with each call, so `oc-worker.jar` starts without an implementation. It calls the contract on the thread of its caller, so core keeps the current tenant (decision 15). The test runs in core in the 2 deployment shapes, without a transport (decision 49).

The spec gives the connector session to each request of a connector, so it is its own part (design guide rule 12). The part `session` uses `store`, and the part `test` uses `session`, `store` and `values`. No new feature dependency.

## Decisions

1. **The place of the run of the authentication steps.** Which building block finds, orders and sends the authentication steps? Options:
   - (a) A block of `execution`. It asks a contract of `common` for the kept values, and core implements that contract.
   - (b) The part `test` of core, with the Request Builder and the request client.

   Recommended: (a), because the engine must use the same rules (decision 3), and a worker has no database (decision 9). The first operation of the contract gives the valid kept values. For a missing value, it calls the send of the steps that the run gives and keeps the new values. Thus 1 operation starts and ends the wait of plan decision 3. The second operation ends the connector session. Candidate for section 7 of the architecture document. It closes a part of 2 open decisions: the place of the value of a step item, and the placeholder and OCEL.

2. **The stored form of the connector session.** Where does core keep the connector session? Options:
   - (a) The field `session` of the connector document holds the invoker revision number. Each kept value has its item name, secret ID and lifetime end, and is 1 secret of the tenant.
   - (b) A new collection, with 1 tenant document for each connector session.
   - (c) As (a), but 1 secret holds all kept values of the connector session.

   Recommended: (a). The reset already removes the test result in its conditional update (decision 49), so the same update removes the connector session. Option (b) needs a second write without a transaction. Option (c) must decrypt the other kept values to write 1 (decision 45). Candidate for section 7 of the architecture document; the spec asks the architect agent for this record.

3. **The place of the lock for 1 send of the authentication steps.** Which building block holds the lock of CAU-05? Options:
   - (a) The part `session` of core, with 1 lock in memory for each tenant and connector key.
   - (b) The run in `execution`, with 1 lock for each connector.

   Recommended: (a). The engine does not know about tenants (decision 11), so a key with a tenant cannot be in `execution`. The spec limits the lock to 1 core instance.

4. **The values of a step response.** How does the run get the texts that the step references find? Options:
   - (a) The request client gets the paths of the step references of the step and gives their texts with the outcome.
   - (b) The request client gives the received body and headers, and the run reads the paths.

   Recommended: (a). The request client already keeps a body only for a path that reads it. Its time limit and the memory limit of a path (connectors-test spec, "The result") also cover these paths. No body leaves the request client.

5. **The messages.** Where do the fixed messages come from? Options:
   - (a) 1 template for each reason in the code of the part `test`. The test fills it at its end, and the stored result keeps the text.
   - (b) A message file through the message source of Spring. Each read fills the template from the stored reason and its parts.

   Recommended: (a). Option (b) needs the parts of each message in the stored result, or an invoker read in each read. The invoker check also keeps its messages in the code (decision 37). The message shows invoker facts to a sender without an access level on the invoker. Candidate for section 7; the record of plan decision 1 carries it.

## Interfaces and contracts

**Endpoints.** No new endpoint.

| Method and path | Change |
|---|---|
| `POST /api/connectors/{key}/test` | The response gets the list `steps`. The result gets `step` and `message`. An authentication step without an accepted address gives the 409 of the connectors-test spec. |
| `GET /api/connectors/{key}` | The read gets `session`, and its result gets `step` and `message`. |
| `GET /api/connectors` | The result of each entry gets `step` and `message`. |
| The 2 change endpoints and the 2 delete endpoints | A change that removes the result, and a delete, also remove the connector session (CAU-04). |

The code describes `no-value` and each new field (decision 43).

**The stored form.** The connector document gets the field `session` of plan decision 2. The stored result gets `step` and `message`. Each write of the connector session is 1 conditional update with the revision number that the test read. It keeps the revision number (plan decision 2). The secrets come first, and core deletes them when the update matches nothing (decision 46). After the update, core deletes each replaced secret.

A connector session with another invoker revision number than the invoker counts as `none`, as the test result does (decision 49). The run uses no kept value of it. The next write of the connector session, a change of the reset or a delete removes it.

**The addresses.** Before the first send, the Request Builder compares the address of each request with the accepted addresses (decision 50). It examines the final URL before each send (decision 49).

**The types.**

- The run of 1 request. It gives the outcome of each request in its order, with the step ID, the reason, the status code and the duration.
- The contract of the kept values in `common.connector` (plan decision 1). It is the 1 new contract; no other SPI changes.
- The Request Builder gets the values of the step items. It makes the value of each computed item (spec, "The values of the private items").
- The request client gets the paths of the step references, and the outcome gives their texts (plan decision 4).

A text form of these types shows no value. The transport and `invoker::connectors` do not change.

**Settings and properties.** None. No new dependency.

## Test strategy

| Criterion | Unit tests (`execution`, core services) | Full-application tests (MongoDB, WireMock) |
|---|---|---|
| CAU-01 | The value of a computed item, `encode`, an item without a value | The Base64 value at WireMock, no value in a response or a log line |
| CAU-02 | The steps that a request needs, their order, an unused step | The order at WireMock, 409 for a step address |
| CAU-03 | A kept value without a request, a step item without `lifetime` | `session` in the read, a second OpenCelium user with `execute`, the end of a lifetime with `MutableClock` |
| CAU-04 | — | Each change of the reset, an invoker change, the delete and its secrets |
| CAU-05 | 2 threads and 1 lock in core, in a controlled order | 2 parallel tests and 1 token request at WireMock |
| CAU-06 | 401 and 1 repeat, a second 401, 403 | A repeat after 401 at WireMock |
| CAU-07 | The status of each reason in an authentication step | A step with 401 and its `step` |
| CAU-08 | The message of each reason, without a value | No value, header or body in a message or a log line |
| CAU-09 | The list of each request, with a repeat | `steps` in the response, and not in the read |

The test of the lock is a unit test of core.

The fakes and fixtures:

- WireMock as the external system, with its record of each request
- `InvokerFiles` with an invoker with authentication steps, a computed item and a step item with `lifetime`
- `ConnectorRequests`
- `GatedSecretProvider` for a secret write that waits or fails
- `SessionJwtFixture`, `UserFixture` and `MutableClock`

## Risks

| Risk | How the plan handles it |
|---|---|
| A kept value is a Java text during a request (design guide rule 8). | Core zeroes the secret bytes after the decode. The reviewer accepts the text as an exception, as for the connectors-test feature. |
| Core stops between a secret write and the update of the connector session. | A ciphertext without a connector stays, as decision 45 accepts. No document names it, and no API reads it. |
| 2 core instances each write a connector session. | The update matches only the connector session that core read just before the write. The second update matches nothing, and core deletes its new secrets. |
| A step value moves the address of the final URL after a sent step. | A private item in the scheme, the host or the port gives no address before the first send (decision 50). The check before each send stays. A failure gives the 409 of `no-address` and keeps no result or value (assumption). |
| A test, and a test that waits for the lock, holds a thread of Tomcat for each request. | Each request has the limit `timeoutSeconds`. The design accepts it. |
| A step value with a control character goes into a header. | The request client refuses the header, and the test gives the status code 500 without a value and keeps no value (decision 49). The design accepts this risk. |
| A step reference cannot read a JSON body above the limit of a path `body.$`. | The step gets `no-value`, and its message names the path. |
| `steps` and `message` show the status code, the time and the host of each step. | They give more facts for a probe of the addresses that core reaches. The open decision on these addresses must close before the cloud mode offers the test. |
| A message can show a part of a value. | A unit test examines the template of each reason. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document has the records of plan decisions 1 and 2. Section 3.2 has the contract of `common.connector`. Section 3.3 has the block of `execution.authentication` and the changed rows of the Request Builder and the request client. Section 3.4 names the connector session.
- The open decisions on the place of the value of a step item and on the placeholder and OCEL name what this feature closes.
- The architecture document and the writing guide are updated when the plan changes them.
