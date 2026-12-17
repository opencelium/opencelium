# Proxy: the plan

## Approach
The settings service gets a second owner: a tenant setting is a tenant document of `tenant_settings`, and its secrets are secrets of the tenant. A new feature package `core.proxy` declares the tenant setting `proxy.servers`, the rules of the proxy fields and the effective proxy. The connector document keeps the connector proxy, with the proxy password as 1 secret of the tenant. A connector test calculates the effective proxy and reads the proxy password at the moment of use. The request client of `execution` gets the proxy with the no-proxy hosts. It selects the proxy for the host of each request and sends the proxy username and the proxy password to the proxy only.

## Modules and packages

| Package | Module | Content |
|---|---|---|
| `core.settings` | core | The owner of a setting, the tenant settings, the rule of each owner in the settings API, and 2 new field rules of a list item (plan decision 3). |
| `core.proxy` | core | The setting `proxy.servers` with the rule of its feature, the rules of the proxy fields for the 2 proxy levels, and the effective proxy of a connector (plan decision 1). |
| `core.connector.store` | core | The stored connector proxy, the writes and the delete of the proxy password, and the reset of the test result. |
| `core.connector.values`, `core.connector.edit` | core | The field `proxy` of a make and of a change of the values, and the kept-credential rule for a change of the connector proxy. |
| `core.connector.test` | core | The effective proxy of the test and the read of the proxy password after the address comparison. |
| `execution.request` | execution | The proxy of 1 request, the form of a proxy URL and of a no-proxy host, the selection by the no-proxy hosts, the proxy authentication, and the reason `proxy` (plan decisions 4 to 6). |
| `core.authz` | core | The permission rules of a sender for the settings API (plan decision 2). |

The proxy of 1 request is in `execution.request`, because only the request client uses it. The form of a proxy URL and of a no-proxy host has 1 reader there, and the rules of `core.proxy` use it (section 3.1). `core.proxy` keeps the rule of `proxy.servers` with at most 1 item. The settings service applies the kept proxy password and the proxy password only with `username` (plan decision 3).

The 2 deployment shapes behave the same, because the test runs in core (decision 49).

## Decisions

1. **The place of the proxy rules.** Which package holds `proxy.servers`, the rules of the proxy fields and the effective proxy? Options:
   - (a) A new feature package `core.proxy`. The connector feature uses it, and the workflow feature uses it later.
   - (b) The connector feature.

   Recommended: (a), because a raw request node has no connector but uses the same global proxy. Placement only: a row in section 3.4.

2. **The permission rule of the settings API.** The method security does not see the setting keys of a body. How does the settings API apply the rule of each owner (spec, the tenant settings rules 2 and 4)? Options:
   - (a) The method security needs 1 of the 2 rules. Then the access control examines the rule of the owner of a change. A read gives the settings of each owner whose rule the sender passes.
   - (b) A read needs the 2 rules.

   Recommended: (a), because a future tenant admin of the cloud mode then reads the tenant settings alone. The access control stays the 1 place of each rule (decision 22). It refuses a change, so the access-denied handler writes the 403 (decision 23). The endpoint descriptions give the rule of each owner (decision 43). Candidate for section 7, in the record of plan decision 3.

3. **The service of the tenant settings.** How does core keep the settings of the 2 owners? Options:
   - (a) 1 settings service and 1 setting registry. Each setting definition names its owner. A second repository keeps the tenant settings on the tenant-document access. The secret of a tenant setting is a secret of the current tenant.
   - (b) A second service for the tenant settings, with its own API.

   Recommended: (a), because the kept-secret rules of decisions 30 and 31 then apply in 1 place. Only the settings service reads and writes `tenant_settings`, the same as `settings` (section 6.9, rule 4). A list item gets an optional field without a default, and a field that its secret needs. This changes the clause of decision 30 on a kept secret and the clause of decision 31 on a required field. It closes the open decision on the collection of the tenant settings in the self-host mode. Candidate for section 7 of the architecture document.

4. **The proxy authentication in a tunnel.** The JDK client refuses basic authentication on a tunnel, because `jdk.http.auth.tunneling.disabledSchemes` is `Basic` by default. The JDK reads it 1 time for the JVM. How does an `https` request get through a proxy with a proxy username (PRX-06)? Options:
   - (a) Each application sets the system property to an empty value in its start method.
   - (b) The request client uses Spring RestClient on Apache HttpClient 5, 1 client for each request. Its proxy authentication applies to 1 client only.
   - (c) No `https` request through a proxy with a proxy username.

   Recommended: (b), because (a) turns off a security default of the JDK for each HTTP client of each installation, also without a proxy. With (a), the library also depends on start code that the full-application tests do not run. The cost of (b): 1 runtime dependency of `execution`, and the limits of the request client must pass again on the new client. This changes the clause of decision 49 on the HTTP client. Candidate for section 7 of the architecture document, with plan decision 6. Option (c) fails PRX-06.

5. **The time of the proxy authentication.** When does the request client send the proxy username and the proxy password? Options:
   - (a) With the first request to the proxy, also for the `CONNECT` of a tunnel.
   - (b) After the status code 407 of the proxy.

   Recommended: (a), because 1 request to the proxy is sufficient. No source confirms (a) for the `CONNECT` of Apache HttpClient, so the unit test of PRX-06 examines the first `CONNECT`. Option (b) is the fallback.

6. **The place of the no-proxy hosts.** Which building block selects the proxy for the host of a request (spec, the effective proxy, rule 3)? Options:
   - (a) The request client. Core gives it the proxy of the connector and the no-proxy hosts.
   - (b) Core, from the address of the prepared request, before it calls the request client.

   Recommended: (a), because an OCEL expression of a workflow node gives the host only in the engine. Thus the engine and the test use 1 rule (decision 3). Candidate for section 7 of the architecture document, in the record of plan decision 4.

## Interfaces and contracts

**Endpoints.** No new endpoint. `GET` and `PATCH /api/settings` also give and change the tenant settings, with the rules of plan decision 2. The make, the read and the change of the values of a connector get the field `proxy`. The delete of a connector also deletes its proxy password.

**The settings.** 1 tenant setting, `proxy.servers`, a list setting (decisions 30 and 31). Its address field is `url`, its secret field is `password`, and `no-proxy-hosts` is a list of texts. By section 6.4, the proxy password is a secret of the tenant, and the other fields are a tenant setting (decision 20). `username` is optional, and `password` needs it (spec, the proxy fields, rule 3). No bootstrap property.

**The stored form.** The tenant settings are 1 tenant document of `tenant_settings` for each tenant. Its document ID gives the 1 document, so the collection needs no index. The connector document gets the subdocument `proxy` with the mode, the proxy URL, the proxy username and the secret ID of the proxy password. The secret ID follows the stored form of a protected value (decision 45). A change writes the proxy password in the order of decision 46.

**The types.** `core.proxy` gives the rules of the proxy fields and the effective proxy of a connector, without the plaintext. `execution.request` gives the proxy of 1 request: the proxy URL, the proxy username, the proxy password as bytes and the no-proxy hosts.

The proxy of 1 request hides its content, and the request client zeroes its bytes after use (design guide rule 8). The reason `proxy` comes from 407, a failed connection to the proxy and a refused tunnel. A 502, 503 or 504 can come from the external system, so it keeps `status-code`.

**Dependency.** Apache HttpClient 5 (`httpclient5`) at runtime of `execution`, with the version of the Spring Boot BOM (plan decision 4). Its license and known vulnerabilities get a check before the add. Task 1 adds records 51 and 52. A refactoring PR before task 3 moves the request client to it, and the tests of the request client pass without a change.

**Feature declarations.** `core.settings` uses `tenant`, `core.proxy` uses `settings`, and `core.connector` uses `proxy`. `core.proxy` uses no connector type.

## Test strategy

| Criterion | Unit tests | Full-application tests (MongoDB) |
|---|---|---|
| PRX-01 | The rule of `proxy.servers`: the proxy URL, the no-proxy hosts, the proxy password without `username` | Save and read, `****`, 403, 400 for 2 owners, the tenant document and the secret of the tenant |
| PRX-02 | The kept proxy password for the same proxy URL and for a new one | 400 for the global proxy and for the connector proxy, also for the owner |
| PRX-03 | — | The read, `inherit` by default, no proxy password in a response or a log line |
| PRX-04 | The kept-credential rule for each change of the connector proxy | 400 for an OpenCelium user with `edit`, no change for the owner |
| PRX-05 | — | `not-tested` after a change of the connector proxy |
| PRX-06 | The proxy authentication for `http` and in a tunnel. The external system gets the header `Authorization` of the connector and no proxy password | The test through the global proxy |
| PRX-07 | — | The own proxy wins, `none` uses no proxy |
| PRX-08 | The no-proxy match: equal hosts, `*.` and a host name, case, port | A host of `no-proxy-hosts`, `inherit` without a global proxy |
| PRX-09 | 407, a proxy that is not reachable, a refused tunnel | `down` with `proxy` |

The tests use a test proxy on the loopback address. It forwards `http`, opens a tunnel for `CONNECT`, records the header `Proxy-Authorization`, and can answer 407. The test proxy is in the test fixtures of `execution` (the Gradle plugin `java-test-fixtures`, no dependency), so core uses the same fake.

The fakes and fixtures:

- the test proxy and `FakeExternalSystem` (WireMock) as the external system
- `SettingsRequests` and `ConnectorRequests`
- `InvokerFiles`, `SessionJwtFixture` and `UserFixture`

## Risks

| Risk | How the plan handles it |
|---|---|
| The new HTTP client changes a limit of the request client, for example the time limit or the TLS switch. | The refactoring PR keeps each test of the request client without a change. |
| Spring selects Apache HttpClient for a client that names no HTTP client. | Each client of core and of the worker names its HTTP client, as the OIDC client does. |
| The HTTP client sends the proxy password to the external system. | A unit test examines the request of the external system (PRX-06). |
| The proxy password goes to the proxy without TLS. | The spec accepts it. The open decision on encrypted connections keeps it. |
| The basic authentication makes a Java text from the proxy password, and core cannot zero a text. | The plan accepts this copy for 1 request, the same as the header of a protected value. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The architecture document has the records of plan decisions 2 and 3, and of plan decisions 4 and 6.
- The notes of decisions 20, 22, 30, 31, 33, 46 and 49 point to the 2 records.
- Sections 3.3, 3.4, 6.4, 6.8 (the test proxy) and 6.9 (rule 4), and the open decisions, show the change.
