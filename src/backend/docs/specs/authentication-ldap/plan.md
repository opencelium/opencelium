# Authentication with LDAP: the plan

## Approach
The LDAP login strategy is 1 more login strategy of the self-host mode (decision 10). The login endpoint of the authentication feature selects the strategy from the OpenCelium user of the name. An unknown username and an LDAP OpenCelium user get the LDAP login strategy. Each other OpenCelium user gets the local login strategy (AL-04). The LDAP client binds and searches with the timeout for each request, inside the total wait of the spec. The users block finds or makes the LDAP OpenCelium user, and the session service starts the session. The LDAP configuration is a list setting of decision 30 with at most 1 item. Its rule binds with the bind password of the change before the save.

## Modules and packages
All the code is in `core`, because a login is a part of core (decision 10). `common` and `execution` have no login strategy, and a worker logs nobody in.

- `core.auth.login`: the selection of the login strategy.
- `core.auth.ldap`: the LDAP login strategy, the LDAP client, the setting definition of the LDAP configuration, its rule, and the warning at each start. The rule writes that warning at each change. The LDAP client binds and searches. The LDAP client has no endpoint, no database access and no setting, as the OIDC client of `core.auth.oidc`.
- `core.user`: the LDAP link on the user document and its unique index. Also the rules that find or make an LDAP OpenCelium user.
- `core.settings`: the list form of decision 30 gets a list of texts and a default for an item field (plan decisions 2 and 4).

Only core logs a person in, so the 2 deployment shapes behave the same. Each core instance reads the LDAP configuration from the database (plan decision 6). The feature adds no module.

The open decision on the encryption of a connection that carries a secret stays open: the plain-LDAP option of the spec applies to LDAP only.

## Decisions

1. **The LDAP library.** Which library binds and searches? Options: Spring LDAP; the LDAP library of the tests in production; the LDAP provider of the JDK alone. Recommended: the provider of the JDK for each connection and bind, and the filter encoder of Spring LDAP for the search filter (RFC 4515, AL-06). The provider takes the password as bytes that the caller zeroes, and Spring LDAP takes it only as a text. An `ldaps` connection uses the trust store of the JVM and examines the host name. The build keeps `spring-ldap-core` and the in-memory LDAP server of the tests. It removes `spring-security-ldap` and the 2 LDAP starters, which no code uses. Their `spring.ldap.*` bootstrap properties do not fit a runtime setting (decision 13).

2. **The form of the server URLs.** Which form has the list of server URLs? Options: an item field with a list of texts; 1 text with a space between the server URLs. Recommended: a list of texts, because each server URL is an address of the bind password. Thus only a new server URL must give the bind password again (AL-01). This changes the list form of decision 30: candidate for section 7 of the architecture document; the architect agent drafts the record.

3. **The advanced items in the settings API.** Where are the advanced items? Options: fields of the item; an object `advanced` in the item; a separate setting key. Recommended: fields of the item, for example `timeout-seconds`. An object in the item is a new type of the settings package for 1 feature. The rule of a separate setting key does not get the timeout of the change for the bind at the save (AL-01).

4. **The default of an advanced item.** Which building block applies it? Options: the settings service, through the default of an item field; the LDAP login strategy. Recommended: the settings service, as for the plain-LDAP option and the email-link option of OIDC. Thus a read of the settings API shows the timeout that core uses. The settings service also gives the rule of a change each item with its defaults. Decision 30 gives an item field no default: candidate for section 7, in the record of plan decision 2.

5. **The bind at the save.** Where does core examine the bind DN and the bind password of a change? Options: the rule of the LDAP setting, with the secret of the change; a separate endpoint that tests an LDAP configuration. Recommended: the rule, because the settings API stays the 1 path of a change (decision 30). A refused bind changes nothing (AL-01). The bind goes to the server URLs of the change in their order, with the timeout of the change. For a kept bind password, the rule reads the plaintext through the secret provider SPI (decision 30). The rule gets the stored value that the check of the kept secrets examined, from 1 read. This use of a secret is new for the whole system: candidate for section 7; the architect agent drafts the record.

6. **The read of the LDAP configuration.** When does the LDAP login strategy read it? Options: at each LDAP login, through the settings service; at a change notification of the settings service; from a copy with a time limit. Recommended: at each LDAP login, because the settings service reads the database at each call. Thus a changed timeout applies at the next LDAP login on each core instance. The open decision on the change notifications stays open.

7. **The key of the LDAP link.** What identifies the LDAP account? Options: the DN; an ID attribute, for example `entryUUID` of OpenLDAP; the username at the LDAP directory. Recommended: the DN, compared in 1 standard form, because a bind must have the DN (AL-03). The spec has no item for an ID attribute. A unique index keeps 1 LDAP link for each DN in a tenant.

## Interfaces and contracts
**New public types.**
- The LDAP client of `core.auth.ldap`: a bind with a DN and a password, and a search for the LDAP account of a username. A result is an LDAP account, a refusal, or no LDAP server that answers. The client keeps no password after a request.
- The operation of the users block that finds or makes the OpenCelium user of an LDAP account.

**SPI changes.** None.

**Endpoints.** No new endpoint. `POST /api/auth` (open) takes an LDAP login. `PATCH /api/settings` (rule "installation admin", decision 22) changes the LDAP configuration.

**Error codes** (decision 19). The AL-08 codes come only after a correct LDAP bind (AU-03).

| Endpoint | Code | Status | Criterion |
|---|---|---|---|
| `POST /api/auth` | `invalid-credentials` | 401 | AL-05 |
| `POST /api/auth` | `user-locked` | 403 | AL-08 |
| `POST /api/auth` | `username-taken`, `email-taken` | 409 | AL-08 |
| `POST /api/auth` | `ldap-unavailable` | 503 | AL-07 |
| `PATCH /api/settings` | `invalid-settings`, with the field `errors` (decision 23) | 400 | AL-01, AL-09 |

The problems of the LDAP setting in the field `errors`:
- `invalid-value`: the form, the server URL rules, a new server URL without the bind password, or the cloud mode.
- `ldap-bind-refused`: an LDAP server answers and refuses the bind DN or the bind password.
- `no-ldap-server`: no server URL answers in the timeout of the change.

**Runtime setting.** `ldap.directories` is an installation setting (decision 20), a list with 0 or 1 item (decision 30). Core reads it after the start, so it is not a bootstrap value (section 6.4). The bind password gives access to the LDAP directory, so it is a secret of the installation. The other fields are a runtime setting. The fields of an item:
- `id`: the ID field.
- `server-urls`: the address of the bind password (plan decision 2).
- `bind-dn`, and `bind-password` as the secret field.
- `user-search-base`, and `user-search-filter` with `{0}` for the username.
- `username-attribute` and `email-attribute`.
- `plain-ldap`: off by default.
- `timeout-seconds`: an advanced item (plan decisions 3 and 4).

**Values of the code.** The total wait of 1 LDAP login is a fixed value of the code (the spec). It is not a runtime setting, because it limits the time that 1 request of an open endpoint holds a thread. When it ends, the login gives `ldap-unavailable` (AL-07).

**Bootstrap properties.** None (plan decision 1).

## Test strategy
The fakes and fixtures in `testsupport` of `core`:
- An LDAP directory fixture on the in-memory LDAP server of the tests, with accounts, a bind DN and a count of the requests.
- A server that accepts a TCP connection and never answers.
- The MongoDB test helpers and the test clock.

The tests of the LDAP client are integration tests without Spring: they open a port of the in-memory LDAP server. A mock of the LDAP library does not examine the filter and the timeouts.

| Criterion | Test without Spring | Full-application test |
|---|---|---|
| AL-01 | The list form of `core.settings`; the rule of the LDAP setting | `PATCH /api/settings`: a save, a refused bind, the mask, a kept and a new bind password, the warning |
| AL-02, AL-03 | The LDAP client against the fixture | `POST /api/auth`: a new LDAP OpenCelium user, a found LDAP link |
| AL-04 | The selection of the login strategy | A local OpenCelium user, with 0 requests at the fixture |
| AL-05, AL-06 | The LDAP client: an empty password, 0 or 2 accounts, filter characters | The response of AU-02 |
| AL-07 | The LDAP client with the server that never answers and a short total wait | The 503 response without a server URL |
| AL-08 | The rules of the users block for an LDAP account | A locked user, a taken username, a taken email |
| AL-09 | The rule and the login strategies in the cloud mode | — |

The full-application tests of a refused login examine the application log: it shows no DN, no email and no password.

## Risks
| Risk | How the plan handles it |
|---|---|
| The bind at the save has no total limit, and the spec gives no maximum number of server URLs. A save waits up to N times the timeout. | Only an installation admin changes the setting (decision 22). The timeout of the change limits each LDAP server. A maximum is a change of the spec first. |
| During a slow bind, a second change can delete the bind password that the first change keeps. | No secret goes to a wrong address. The LDAP login fails until a change gives the bind password again. |
| The open login endpoint has no limit for parallel LDAP logins and no rate limit (open question 2 of the authentication spec). Slow LDAP logins can hold all request threads of Tomcat. Password guesses can lock LDAP accounts. | The total wait limits each request. A proxy in front of core limits the rate, as open question 2 assumes. |
| The LDAP library puts the DN, the server address or the answer of the server into its errors. A DN and an email are personal data. | The LDAP client gives fixed reasons. It never logs or passes on a message or a cause of the library. |
| An LDAP server accepts the TCP connection and does not answer, also during the TLS handshake. | A guard around the LDAP steps ends the wait: at a login at the total wait, at a change at the timeout of the change. |
| A bind with an empty password is an unauthenticated bind, which many LDAP servers accept. | The LDAP client sends no empty password (AL-05). |
| A move of an LDAP account changes its DN, and the LDAP link then refuses each login (plan decision 7). | The login gets the AU-02 response. An admin deletes the LDAP OpenCelium user, and the next LDAP login makes a new one without a role. |
| An `ldap` server URL sends the bind password and each LDAP password without TLS. | The plain-LDAP option and the warning of the spec. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 of the architecture document has the records of plan decisions 2, 4 and 5. Section 3.4 has the LDAP login and the LDAP links.
- `docs/security/README.md` has the sequence diagram of the LDAP login.
- The build of core has `spring-ldap-core`, no LDAP starter and no `spring-security-ldap` (plan decision 1).
