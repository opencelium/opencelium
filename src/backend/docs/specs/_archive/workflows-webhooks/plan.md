# Workflows: the webhooks: the plan

## Approach
Core keeps each webhook as a tenant document with the hash of its access key. A record of the installation gives the tenant of a webhook key (decision 84). For a call, core binds this tenant, and it compares the access key before it reads the body. Then it examines the expected parameters, and asks the dispatcher for a run. The dispatcher keeps the start data, encrypted and with an end time, and then the run record. At the turn, the start data goes into the job message, and core deletes its copy. The run queue, the second start and the limits of the runs stay in the dispatcher (decision 82). The schedules bring the access rule, the contract for a moved workflow, and the run without a sender (workflows-schedules plan).

## Modules and packages
The endpoints, the storage and the checks are in `core`, because only `core` has a REST API and a database. The contract of the start data is in `common.transport`, because core writes it and the engine reads it. `execution` puts the start data into the execution data, which already has the references of WWH-08. In the 2 deployment shapes, core gets each call, and the job message has the start data.

`io.opencelium.core.trigger` gets 3 more parts:

| Part | Responsibility | Uses |
|---|---|---|
| `trigger.shared` | The rules that a schedule and a webhook have together: the name, the access through the workflow, the form of the list and of the last run | No part |
| `trigger.webhook` | The stored webhooks, their access keys, the tenant of each webhook key, their endpoints, and the contract for a moved or deleted workflow | `shared` |
| `trigger.call` | The endpoints of a call, its start data, and the check of the expected parameters | `webhook` |

`trigger.schedule` also uses `shared`. A refactoring PR before task 1 moves the rules there. The feature declaration of `trigger` also gets `settings`, for the body limit.

## Decisions

1. **The entry point of a call.** A node can read each header (WWH-08). But Spring logs each argument of an endpoint method, so build rule 6 refuses an argument with all headers. Options: (a) an endpoint method that takes only the webhook key and the servlet request, as the start of an OIDC login does. (b) an endpoint method with the start data as its argument. (c) a servlet filter. Recommended: (a). The method compares the access key first, and then it reads the body. No argument holds the access key, a header or the body. With (b), Spring reads the body before the comparison. With (c), the call is not in the OpenAPI document.
   Held by: test WWH-06, and the test "The access key in no text".
2. **The way through the security filter chain.** The main chain opens an endpoint for 1 method, and it refuses a body above 8 KB there. In a trial, a call with 20 KB got 413, and `PUT` got 401. Options: (a) the published type of `core.auth` for an open endpoint gets a second form. It opens each method of a path. The main chain reads no byte of the body there, and it writes no path into its errors. (b) a security filter chain of its own for the calls. Recommended: (a). Decision 18 already lets a feature open its endpoint. An open endpoint also ignores a bearer token, so the header `Authorization` of another system stops no call. Option (b) changes decision 18.
   Held by: test WWH-04, WWH-05, WWH-07, and the tests "The body" and "The methods".
3. **The place and the encryption of the waiting start data.** Options: (a) a collection of its own with a TTL index. A new operation of `core.secrets` encrypts it with the DEK of the tenant. (b) the secret storage, with a reference in the run record. (c) an encrypted field in the run record. Recommended: (a). The start data can hold personal data, and a crash can leave a copy without a run. MongoDB deletes this copy at its end time. The secret storage has no end time, so with (b) the copy stays. With (c), each read of many run records also reads their bodies. The price of (a): the DEK has 1 more use, so decisions 14 and 33 change.
   Held by: build: rule 2, and the feature boundaries, which permit the operation to `core.dispatch` only. Test: WWH-08.
4. **The names of the operations without a sender.** A wrong use of them opens each workflow of the tenant. Options: (a) 1 name for all triggers, `dispatch::triggers` and `workflow::triggers`. (b) 1 name for each trigger, for example `dispatch::webhooks`. Recommended: (a). A webhook needs the reads and the contract of a schedule, and the same feature uses them. The build permits the 2 names to `core.trigger` only.
   Held by: build: the rule on the names of a feature.

## Interfaces and contracts

**The endpoints.** The group "Webhooks" in the OpenAPI document. The access level is the one on the workflow:

| Method and path | Purpose | Permission |
|---|---|---|
| `POST /api/webhooks` | The make | `edit` |
| `GET /api/webhooks` | The list; `all=true` needs the rule "tenant admin" | `view` |
| `GET /api/webhooks/{key}` | The read | `view` |
| `PATCH`, `DELETE /api/webhooks/{key}` | The change, the delete | `edit` |
| `POST /api/webhooks/{key}/access-key` | A new access key | `edit` |
| `POST /api/webhooks/{key}/call` | A call | Open: the access key |
| `POST`, `GET /api/webhooks/{key}/call/{accessKey}` | A call | Open: the access key |

- A response with a new access key has the header `Cache-Control: no-store`, as in decision 57.
- No response to a request on the 2 call paths has the path of the request, because the path can hold the access key. Thus the call answers each method, and each error that reaches it.

**The published types, by responsibility:**

- `core.auth`: the second form of an open endpoint (decision 2 of this plan).
- `dispatch::triggers`: the start by a schedule, and the start by a webhook with its start data. The results of the second one are: started, skipped, run queue full, and no workflow. It also gives the 3 limits of the execution data for the check.
- `workflow::triggers`: the reads and the contract of the workflows-schedules plan. `trigger.schedule` and `trigger.webhook` each implement the contract.
- `secrets::start-data`: encrypts and decrypts the start data of 1 run. The ciphertext is bound to the tenant and the run ID, so a copy in another document does not decrypt.
- `core.monitoring`: a run record with a webhook in place of a sender, and the last run of given webhooks. It also gives a run ID before the write of the run record.
- `common.transport`: the start data as an optional field of the job message. Decision 78 gives the rule for the format number.

**The check of the expected parameters.** `execution.path` reads the body, as for a node. With the same settings, a node gets each value that passes the check.

**The access key.** The hash is SHA-256 without a key (decision 21). 32 random bytes need no slow hash. The comparison needs the same time for each incorrect access key.

**The run of a webhook.** The turn leaves out the check `sender-locked` also for the kind `webhook`. Such a run always has start data, also for an empty call.

**The life of the start data.** The dispatcher examines `skip` and the run queue before it writes the start data. A start that then gets no run record deletes it. Each turn deletes it, also a failed one, and so does a stop before the turn.

**The collections.**

- `webhooks`: tenant documents. An index has the tenant and the workflow. Each write changes only its own fields, so a change by an OpenCelium user keeps `refused`.
- `webhook_tenants`: data of the installation (decision 84).
- `run_start_data`: tenant documents of `core.dispatch`, with the run ID as the key. The end time is 1 minute after the latest start time of the run.
- `runs` gets a partial index on the tenant, the webhook and the time of the request.

**The settings and the bootstrap properties.** 1 installation setting, `webhooks.max-body-size-mb`. Core can start without it, and it is no secret (architecture section 6.4). No new dependency.

**The log and the error page.** The default configuration of `core` limits 4 loggers that write the link of a call. `org.apache.catalina.authenticator` writes each link. `org.apache.catalina.valves.RemoteIpValve` and `org.springframework.web.filter.ForwardedHeaderFilter` write it behind a proxy. `org.apache.coyote.http11.Http11Processor` writes it after an incorrect character. The property `spring.web.error.include-path` is `never`, because the error page shows the path.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WWH-01, WWH-02, WWH-03 | Full application, with 3 OpenCelium users: `edit`, `view` and no access |
| WWH-04, WWH-05, WWH-06 | Full application with a real web server. WWH-05 also in the cloud mode, with 2 tenants in 2 databases |
| WWH-07 | Full application, with recorded job messages, so that a run stays open |
| WWH-08 | Full application, from the call to the request of a node. Unit tests in `common` and in `execution` |
| WWH-09 | Unit tests with a table of types and values. 1 full-application test for each `in` |

More tests:

- **The access key in no text:** a correct call, an incorrect access key, 405, multipart, and no database. Also an incorrect character in the link and in the header. The parent loggers are at TRACE. No log line, run record or response has the access key.
- **The methods:** each other method on the 2 call paths, with `HEAD` and `OPTIONS`.
- **The body:** a form, a text and a body without a known length, at the limit and 1 byte above it. A large body with an incorrect access key gets 404. A call with a foreign bearer token starts a run.
- **The start data:** the stored document has no readable value. It is absent after 409, after 429, after a turn, after a failed turn, and after a stop. A run without its start data fails.
- **The writes in 2 databases:** a crash after each write of a make and of a delete.

The tests use the clock, the cloud start, and the recorded and opened job messages of `testsupport`.

## Risks

| Risk | How the plan handles it |
|---|---|
| Many large bodies at the same time fill the memory. | Core reads a body only after a correct access key. The default limit is 1 MB. The check waits for free memory, as a run does. |
| The start data does not fit in 1 document of MongoDB (16 MB). | The document is compressed. The worst measured body of 10 MB needs less than 15 MB. |
| A crash leaves start data without a use. | The TTL index deletes it. A backup keeps the ciphertext until its retention ends (decision 14). |
| AES-256-GCM with random IVs permits 4,294,967,296 encryptions with 1 DEK. | Each accepted call uses 1. The plan accepts this limit, and decision 14 names it. |
| 2 tenants get the same webhook key. | A make writes `webhook_tenants` first. Its unique ID refuses the key, and core makes another one. |
| A crash comes between the 2 databases. | A make writes the record first, and a delete removes it last. A record without a webhook stays, and a call gets 404. |
| A crash leaves a webhook without its workflow. | A read and a call get 404, and the call deletes the webhook. |
| The operator switches on the access log of Tomcat, which writes each link. | It is off by default, and the OpenAPI document gives a warning. |
| During an upgrade, an old engine gets a run of a webhook. | It refuses the job message, and the run fails (decision 78). |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Architecture section 3.4 has the webhooks in the rows of the triggers, the Execution Dispatcher, the run records and the keys. Section 6.4 has a row for the body limit.
- Decisions 14 and 33 and architecture section 6.5 name the start data as the second use of the DEK of a tenant.
- Architecture section 6.9 names `webhook_tenants` and the limit of `secrets::start-data`. Its rule 6 says that the full request is an entity with the headers and the body.
- The engine document names the kind `webhook` and the form of the start data.
