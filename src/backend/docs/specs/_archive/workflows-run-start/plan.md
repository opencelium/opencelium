# Workflows: the start of a run: the plan

## Approach
A start is 1 operation of the Execution Dispatcher. It asks the workflow feature for the workflow, and the access control for the access levels of the owner. Then each feature with a resource gives the data of its resources for a run, or the reason why the owner cannot use one. The check and the data come from the same read. A secret stays a secret reference until `core.secrets` encrypts it with the key of the run. The same building block compresses, encrypts and signs the job message. The run feature writes the run record, and then the `local` transport gives the bytes to the run intake of the engine. The run intake opens and examines them, and it reports a refused job message through a contract.

## Modules and packages

| Package | Content |
|---|---|
| `common.transport` | The job message, its JSON form, the layout of its bytes, the transport SPI and the contract of the reports. No cryptography. |
| `execution.secrets` | It examines the signature, opens the bytes and decrypts 1 secret. |
| `execution.engine` | The run intake: the first 2 steps of the engine document, section 3 |
| `execution.transport` | The `local` transport |
| `core.trigger` | The endpoint of the start |
| `core.dispatch` | The checks, the data of a run, the limits and the 3 settings |
| `core.monitoring` | The run records and their read endpoint |
| `core.secrets.run` | The key of a run, the encryption of its secrets and the seal of the job message |
| `core.secrets.keys` | The 2 key pairs of core |
| `core.authz` | The access levels of the owner of a workflow at a run |

- The seal needs the keys and the secrets of core, so it is in `core`. A worker also opens a job message, so the open is in `execution`.
- `core.workflow`, `core.connector`, `core.variables` and `core.proxy` each get 1 published operation for a run. `core.invoker` gets 1 for the connector feature only, without an access level on the invoker.
- The features have 1 direction: `trigger`, `dispatch`, `monitoring`, `workflow`.
- The 2 deployment shapes use the same run intake and the same bytes. The host application makes the run intake, the open and the `local` transport, because core implements their 2 contracts. A worker has none of them until the spec of the workers.

## Decisions

1. **The owner of the run record.** The start of a run writes it first, and the log collector changes it later. Which feature owns the collection? Options:
   - (a) `core.monitoring`. The dispatcher calls it for each write.
   - (b) `core.dispatch`, until the feature of the run log moves it.

   Recommended: (a). Only the owner changes the data, and section 3.4 has the log collector there. Option (b) moves a collection between 2 features.
   Held by: build: the feature boundaries.

2. **The end of the wait.** What changes a waiting run to `failed` at its latest start time (WRS-06)? Options:
   - (a) The time. The document keeps `waiting`, and the 1 service of the run records calculates the state. A query gets the time as a condition.
   - (b) A background task that changes the documents of each tenant after a fixed interval.

   Recommended: (a). It is exact, also after a restart, and it needs no list of the tenants.
   Held by: test: WRS-06.

3. **The size of all waiting runs.** How does core know the sum for `runs.max-waiting-size-mb` (WRS-07)? Options:
   - (a) Each core instance counts the job messages that it gave to its engine, in memory.
   - (b) Each run record holds the size, and each start calculates the sum.

   Recommended: (a). The limit protects the memory of 1 core instance. With option (b), a start reads the database of each tenant in the cloud mode.
   Held by: test: WRS-07.

4. **The form of the job message.** The open decision "Job message contract" names a codec interface. Options:
   - (a) JSON, with 1 writer and 1 reader in `common.transport`. The format number names the form.
   - (b) A codec interface, with JSON as its first implementation.
   - (c) Protobuf.

   Recommended: (a). The nodes are JSON, and the compression removes most of the size. An interface with 1 implementation has no reason. This closes the open decision. Candidate for section 7 of the architecture document; the architect agent drafts the record.
   Held by: test: WRS-09.

5. **The algorithms of the 2 key pairs.** The worker key file holds these keys (decision 77). Options:
   - (a) X25519, HKDF-SHA256 and AES-256-GCM for the key of a run, in the sequence of RFC 9180 (HPKE, base mode). Ed25519 for the signature. The JDK has them.
   - (b) RSA with 3072 bits for the 2 purposes.
   - (c) The JOSE library of the session JWT.

   Recommended: (a). A key is short, so an operator can copy it as 1 line. An RSA key pair needs 0.1 to 0.6 seconds, also at the start of each full-application test. Option (c) adds a library to `execution`, and its text form makes each job message a third larger. With option (a), our code joins 3 steps of the JDK, so it follows a standard with test vectors. Candidate for section 7 of the architecture document; the architect agent drafts the record.
   Held by: test: WRS-08, WRS-09 and the test vectors of RFC 9180 for AES-128-GCM.

6. **The place of the 2 private keys.** Options:
   - (a) A new collection, `job_message_keys`, with 1 document for each purpose and version.
   - (b) The collection `signing_keys`, with a field for the purpose.
   - (c) The secret storage of the installation.

   Recommended: (a). It follows the rules of the signing key (decision 17). With option (b), the loader of that key can read a key of another purpose. A key pair is key material and not a secret (decisions 73, 77), so option (c) is the wrong place.
   Held by: test: a changed document stops the start of core.

7. **The way of a secret into the job message.** Options:
   - (a) A feature gives the secret reference. `core.secrets` decrypts the secret and encrypts it with the key of the run, in 1 operation.
   - (b) The dispatcher reads the plaintext and gives it to the seal.

   Recommended: (a). No plaintext leaves `core.secrets`, so no other feature can write it to a log. The 1 exception is a value that core kept as text before the invoker made its item `protected`.
   Held by: test: WRS-08.

8. **The answer of the engine.** How does core learn that the engine refuses a job message (WRS-09)? Options:
   - (a) The run intake reports it through a contract of `common.transport`, and `core.monitoring` implements the contract.
   - (b) The call of the transport returns the refusal.

   Recommended: (a). A worker refuses a job message long after core gave it to the broker. Thus only option (a) is the same in the 2 deployment shapes (decision 75).
   Held by: test: WRS-09.

## Interfaces and contracts

**The endpoints.** A session JWT is sufficient, and the access level is on the workflow.

| Endpoint | Access level | Error codes |
|---|---|---|
| `POST /api/workflows/{key}/runs` | `execute` | 403 `access-denied`, 404 `workflow-not-found`, 500 `start-failed` |
| `GET /api/runs/{run}` | `view` | 404 `run-not-found`, 500 `read-failed` |

**The run record.** It is a tenant document of the collection `runs`. Its document ID is the run ID, 128 random bits in lower-case letters and digits, because a folder of the engine gets the same name. The dispatcher asks `core.monitoring` for the write before it gives the job message to the transport. A failure is 1 conditional update, only for a run that waits at that time. Each core instance keeps the tenant of each run that it counts for `runs.max-waiting-size-mb`, so a report needs no tenant.

**The bytes of a job message.** Each format starts with the format number and the run ID in readable form. Thus the run intake can name the run of a job message that it cannot open. Then come the encrypted key of the run, the encrypted data and the signature of all bytes before it. The engine examines the signature before it decrypts. The reader refuses an unknown field. Thus each change of the form gets a new format number when a released engine knows the old form.

**The secrets.** The associated data of each ciphertext has the run ID and the place of the secret. Thus a ciphertext at another place does not decrypt.

**The transport SPI.** It has 1 operation: give the bytes of 1 job message to an engine. The dispatcher uses `local` when `broker.host` has no value. The selection of a `custom` transport comes with the second transport.

**The keys.** Core makes the 2 key pairs at the start, after the signing key, and holds them in memory. `execution.secrets` declares a contract for the private key of the engine and the public key of core, and `core.secrets.keys` implements it.

**The data of a run.** Each published operation gets the access levels of the owner and the keys or names that the nodes use:

- The workflow feature gives the nodes, the order, the applied settings and the uses of connectors and global variables. Each use has its alias and its path.
- The connector feature gives the values, the authentication steps, and the pagination with its start value and the error conditions of each named operation. It follows the connector test for a stored value whose item changed its access.
- The variables feature gives the values, the addresses and the workflow limit.
- The proxy feature gives the global proxy and the effective proxy of a connector, with a secret reference as the proxy password.

**The settings.** The 3 settings of the spec are runtime settings of the installation (decision 20). Core reaches the database without them, and they give no access (section 6.4).

**The build rules.** Rule 2 of section 6.9 gets its second place, `execution.secrets`. Only `core.dispatch` can use the published types of `core.secrets.run`. The access to `job_message_keys` joins the data of the installation.

The feature adds no bootstrap property and no dependency.

## Test strategy
The full-application tests use the fixtures of `testsupport` for workflows, connectors and global variables, and its clock. A fake transport records or changes the bytes before the run intake gets them.

| Criterion | Test |
|---|---|
| WRS-01, WRS-02 | Full application: the 2 endpoints with each access level, also after the delete of the workflow. |
| WRS-03, WRS-04, WRS-05 | Full application: each code, all errors together, the limit of the errors, an owner with the role `ADMIN` or the delete mark. Unit in `core.authz`: the owner, also in the cloud mode. |
| WRS-06 | Full application: the clock before and at the latest start time, a restart on the same database, a changed setting. Unit in `execution`: the run intake after that time. |
| WRS-07 | Full application: a workflow with large random texts, 2 waiting runs, and `broker.host` with a value. |
| WRS-08 | Full application: a search for each secret in the bytes, the responses and the log lines at the level TRACE. Unit in `execution`: the ciphertexts after the open. |
| WRS-09 | Unit in `execution`: each changed part, an unknown format number, another key. Full application: the run record after a changed job message. |

For the hand tests, a test prints a job message before and after the open.

## Risks

| Risk | How the plan handles it |
|---|---|
| Similar texts compress well, so a small job message can open to much data. | Core counts the data and stops at the limit (WRS-07). The engine memory stays an open decision. |
| A number changes in the JSON form, for example a value with 34 digits. | The reader keeps each number. A test compares each number type. |
| Core stops between the run record and the transport. | It shows `start-too-late` after its wait. |
| A person with write access to the broker changes the readable run ID. | The report changes only a waiting run. |
| The feature workflows-request adds `runs.max-pages`. | The second feature adds it to the job message. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The records 78 and 79 are in `docs/decisions/`.
- Section 6.9 and CONTRIBUTING.md name `execution.secrets` as the second place for key material.
