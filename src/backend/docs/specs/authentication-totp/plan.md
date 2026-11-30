# Authentication with TOTP: the plan

## Approach
TOTP is a layer on the local login strategy (decision 10). After a correct password, the login endpoint examines the TOTP data of the local OpenCelium user. When TOTP is on, core keeps a challenge record and gives the TOTP challenge (AT-03). An open endpoint takes the TOTP challenge with a TOTP code or a recovery code, and the session service starts the session (AT-04, AT-06). The TOTP secret and each recovery code are secrets of the tenant under the DEK of the tenant. Only `core.secrets` calculates a TOTP code. The user document keeps the state of TOTP, the secret references, the wrong-code count and the end of the TOTP block.

## Modules and packages
All the code is in `core`, because a login is a part of core (decision 10). `common` and `execution` have no login strategy, and a worker logs nobody in.

- `core.auth`: the TOTP layer of the login and the TOTP endpoints. Also the challenge record, the setting definition of `totp.max-wrong-codes` and the generation of the recovery codes.
- `core.user`: the TOTP field of the user document and its updates (plan decision 2).
- `core.secrets`: the TOTP secret, the otpauth URI and the comparison of a TOTP code (plan decision 6). Also the storage of the secrets of a tenant (plan decision 7).
- `core.secrets.keys`: the DEK access of the current tenant, and the DEK of a tenant at its first secret (decision 14).

Only core logs a person in, so the 2 deployment shapes behave the same. Each core instance can complete a login, because the challenge record is in the database.

## Decisions

1. **The TOTP library.** Which code calculates a TOTP code and writes the Base32 text of the otpauth URI? Options: code of `core.secrets` on the HMAC-SHA1 of the JDK, with its own Base32 encoder; a TOTP library; a Base32 library. Recommended: code of `core.secrets` on the JDK. RFC 6238 and the Base32 encoder of RFC 4648 are small, and the examples of the 2 RFCs examine them. The build gets no new dependency. A library keeps a TOTP secret in types that core cannot zero.

2. **The place of the TOTP data.** Where does core keep the state of TOTP of an OpenCelium user? Options: a TOTP field of the user document; a TOTP document for each OpenCelium user in its own collection. Recommended: the user document, the same as the OIDC links and the LDAP link. The field holds the state, the secret references, the last accepted time step, the wrong-code count and the end of the TOTP block. 1 conditional update of 1 document then changes the count, the block and the time step together.

3. **The form of the recovery codes.** How does the secret storage keep the 10 recovery codes? Options: 1 secret for each recovery code; 1 secret with the 10 recovery codes. Recommended: 1 secret for each recovery code. A use removes 1 secret reference from the user document in 1 conditional update. Thus 2 requests with the same recovery code start 1 session at most (AT-06), and core encrypts nothing again. After each update, core deletes each secret without a reference, as decision 30 does.

4. **The response of a login with TOTP on.** Which response gives the TOTP challenge (AT-03)? Options: the status code 200 with only the TOTP challenge in the body; the status code 401 with an error code and the TOTP challenge. Recommended: the status code 200. A correct password is not an error, and an error response holds no value that opens a session.

5. **The TOTP challenge.** What is the TOTP challenge, and where is the state between the password and the TOTP code? Options: a random value with a challenge record in the `totp_challenges` collection; a signed token of a fourth type. Recommended: a random value with a challenge record, a tenant document like the login record of decision 29. The record holds the hash of the TOTP challenge, the ID of the OpenCelium user and the end. Core deletes the record in 1 operation after the correct code, so a TOTP challenge starts 1 session at most (AT-04). A signed token cannot stop after 1 use without a record. The open endpoint runs with the current tenant `self-host-tenant` (decisions 15, 29). Candidate for section 7; the architect agent drafts the record. The record also gives the wrong-code count and `totp.max-wrong-codes`.

6. **The calculation of a TOTP code.** Which package calculates a TOTP code with the TOTP secret? Options: only `core.secrets`, under the cryptography rule (decision 21); each package, with the TOTP secret outside the rule. Recommended: only `core.secrets`. The build rule already examines the HMAC-SHA1 of the JDK, and the calculation with a TOTP secret stays in 1 package. The TOTP secret and each recovery code are secrets of the tenant under the DEK of the tenant (decisions 14, 20). The setup response shows the TOTP secret 1 time, and the confirm response shows the recovery codes 1 time (AT-01, AT-02). This changes the clause of decision 13 on a secret in an API response. Candidate for section 7; the architect agent drafts the record.

7. **The storage of the secrets of a tenant.** How does the secret provider keep a secret of a tenant? Options: 1 secret provider that selects the collection from the owner; a second secret provider for the secrets of a tenant. Recommended: 1 secret provider, so a feature uses 1 SPI for each owner. The owner `system` keeps the `secrets` collection (decision 24). Each other owner uses the `tenant_secrets` collection, on the tenant-document access (decision 15). The wrapped DEK of a tenant is in the `keys` collection, also on that access (decisions 14, 17). Thus section 6.9 gets no new exception. This closes the open decision on the collection of the secrets of a tenant in the self-host mode, for the secrets only. Candidate for section 7; the architect agent drafts the record.

## Interfaces and contracts
**New public types.**
- The TOTP building block of `core.secrets`. It makes a TOTP secret of the current tenant and gives its Base32 text and its otpauth URI 1 time. It compares a TOTP code with a TOTP secret at a time and gives the accepted time step.
- The operations of the users block on the TOTP field. They start a TOTP setup, turn TOTP on and off, count a wrong code, and use a time step or a recovery code.

**SPI changes.** None. The secret provider SPI takes the current tenant as an owner (plan decision 7).

**Endpoints.** Each endpoint applies to the OpenCelium user of the session or of the TOTP challenge only.

| Method and path | Purpose | Permission |
|---|---|---|
| `POST /api/auth` | A correct password with TOTP on gives the TOTP challenge (AT-03) | Open |
| `POST /api/auth/totp/login` | The TOTP challenge and a code give the 2 tokens (AT-04 to AT-06) | Open |
| `POST /api/auth/totp/setup` | Starts the TOTP setup (AT-01) | Session JWT |
| `POST /api/auth/totp/confirm` | Turns on TOTP and gives the recovery codes (AT-02) | Session JWT |
| `POST /api/auth/totp/disable` | Turns off TOTP (AT-07) | Session JWT |
| `GET /api/auth/me` | The field `totpOn` (AT-09) | Session JWT |

**Error codes** (decision 19). Each TOTP endpoint also has `bad-request` (400). A wrong code with a session JWT gets 400, because a 401 then means a session JWT that is not valid (AU-06).

| Endpoint | Code | Status | Criterion |
|---|---|---|---|
| `totp/login` | `invalid-totp-code`: a wrong or used TOTP code, or a used recovery code | 401 | AT-05, AT-06 |
| `totp/login` | `totp-challenge-ended`: an unknown or ended TOTP challenge | 401 | AT-05 |
| `totp/login` | `user-locked` | 403 | AT-04 |
| `totp/login`, `totp/disable` | `totp-blocked` | 429 | The TOTP block |
| `totp/setup` | `totp-on` | 409 | AT-01 |
| `totp/setup`, `totp/login` | `totp-not-available`: an OIDC link, an LDAP link or the cloud mode | 409 | AT-08 |
| `totp/confirm` | `no-totp-setup` | 409 | AT-02 |
| `totp/confirm` | `invalid-totp-code` | 400 | AT-02 |
| `totp/disable` | `invalid-credentials`: a wrong password or a wrong code | 400 | AT-07 |
| `totp/disable` | `totp-off` | 409 | AT-07 |

**Runtime setting.** `totp.max-wrong-codes` is an installation setting (decision 20), with the default and the limits of the TOTP block of the spec. Core reads it after the start, and it gives no access, so it is a runtime setting (section 6.4). Core reads it at each wrong code through the settings service.

**Collections.**
- `totp_challenges`: the challenge records, tenant documents with a TTL index (plan decision 5).
- `tenant_secrets`: the secrets of a tenant, tenant documents (plan decision 7).
- `keys`: the wrapped DEK of `self-host-tenant`, next to the system DEK.

**Values of the code.** The spec gives the life of a TOTP challenge, the time of the TOTP block and the time step. They are fixed values of the code, not settings (decision 13).

**Bootstrap properties.** None.

## Test strategy
The fakes and fixtures in `testsupport` of `core`:
- The test clock, for the time steps and the ends of a TOTP challenge and a TOTP block.
- A TOTP code fixture with its own code of RFC 6238. The build rules import no test class, so the cryptography rule does not examine it.
- The user fixture, the login requests, the settings requests and the MongoDB test helpers.

| Criterion | Unit test | Full-application test |
|---|---|---|
| AT-01 | The otpauth URI; the Base32 encoder against RFC 4648 | A setup, a second setup, a setup with TOTP on |
| AT-02 | The recovery codes | A confirm, a wrong code |
| AT-03 | — | A login with TOTP on, a wrong password |
| AT-04 | The calculation against RFC 6238; the time steps | A correct code, a used code, a locked OpenCelium user |
| AT-05 | The wrong-code count and the TOTP block | A wrong code, an ended TOTP challenge, the block |
| AT-06 | — | A recovery code, a used recovery code |
| AT-07 | — | A disable, a wrong password, a wrong code |
| AT-08 | — | An OIDC link, an LDAP link, the cloud mode |
| AT-09 | — | `GET /api/auth/me` with TOTP on and off |
| Plan decision 7 | The collection of each owner | A secret of `self-host-tenant`, the first DEK |

The full-application tests examine the application log: it shows no TOTP secret, no TOTP code, no recovery code and no TOTP challenge.

## Risks
| Risk | How the plan handles it |
|---|---|
| A person with a copied password guesses TOTP codes. | The TOTP block limits the wrong codes of each OpenCelium user on each core instance. |
| A person with the password blocks the TOTP login of another OpenCelium user for 15 minutes. | The open sessions continue (the spec). A proxy in front of core limits the rate. |
| 2 requests with 1 TOTP code or 1 recovery code come at the same time. | Conditional updates accept each time step and each recovery code 1 time. The delete of the challenge record accepts each TOTP challenge 1 time. |
| A proxy or a browser keeps a setup response or a confirm response. | The responses have the header `Cache-Control: no-store`. Core writes no body of a TOTP endpoint to its log. |
| 2 core instances make 2 DEKs at the first secret of a tenant. | The unique index of the `keys` collection accepts 1 DEK of a tenant for each version. The other core instance reads that DEK. |
| A deleted OpenCelium user leaves its TOTP data in `tenant_secrets`. | A follow-up for the user-management feature. |
| A lost DEK of `self-host-tenant` stops each TOTP login. | The guards of decision 14 stop a start with a wrong root key. The admin reset of the user-management feature is the path. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 has the records of plan decisions 5, 6 and 7. The open decision on the collection of a tenant's secrets keeps only the tenant settings.
- Section 3.4 has the TOTP layer, the TOTP field and the storage of the secrets of a tenant. Section 6.4 names the exception of plan decision 6. Section 6.9 names only the installation parts of the secret storage and of the DEK access.
- `docs/security/README.md` has the sequence diagram of the local login with the TOTP step.
- `docs/specs/authentication/spec.md` names the exception of AT-03 to AU-01 and the item of AT-09 in AU-05.
