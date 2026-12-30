# Proxy

## User story
As an OpenCelium user, I want to send the requests of my connectors through a proxy, so that core can reach an external system from a network without a direct connection.

## Context
Many company networks permit a connection to the internet only through an HTTP proxy. A tenant has 1 global proxy, and each connector can use it, its own proxy or no proxy. Sections 3.3, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the data of the current tenant (decision 15). A proxy in this spec is an HTTP proxy.

**The proxy fields.** The global proxy and the connector proxy have these fields:

| Field | Value | Rule |
|---|---|---|
| `url` | The proxy URL | Necessary |
| `username` | The proxy username, not a secret | Optional, 1 to 255 characters without a control character |
| `password` | The proxy password, a secret of the tenant (decision 33) | Optional, only with `username`. 1 to 255 characters, not `****` |

These rules apply to the 2 proxy levels:

1. A proxy URL has 255 characters or less and only the scheme `http`, a host name or an IP address, and a port. An example is `http://proxy.acme.com:3128`. Without a port, the port is 80.
2. A change without `password` keeps the kept proxy password. With a new `url`, the change must give the proxy password again, also from the owner.
3. Without `username`, the proxy has no proxy password. Core deletes a kept proxy password.
4. No response, error or application log line holds a proxy password. A read shows `****`.

**The global proxy.** The tenant setting `proxy.servers` holds the global proxy. It is a list setting with at most 1 item (decisions 30, 31), with these fields:

- `id`, the ID of the item, with 1 to 40 characters.
- The proxy fields.
- `no-proxy-hosts`, the hosts that core reaches without the global proxy: 0 to 100 texts, by default none. Each text is a host name, an IP address, or `*.` and a host name.

These rules apply to the tenant settings:

1. The settings API gives the tenant settings of the current tenant with the installation settings.
2. The rule "tenant admin" permits the read and the change of a tenant setting (decision 41). Another OpenCelium user gets the status code 403.
3. Core keeps the tenant settings of a tenant in 1 tenant document of the collection `tenant_settings`. The document holds only the values that are different from the default.
4. A change gives only installation settings or only tenant settings. A change with the 2 gets the status code 400, and core changes nothing.
5. A change applies to the next connector test without a restart.

**The connector proxy.** The make, the read and the change of the values (connectors-edit spec) have the field `proxy`, with `mode` and the proxy fields:

1. `mode` is `inherit`, `own` or `none`. A make without `proxy` gets `inherit`.
2. `own` must have `url`. `inherit` and `none` have no other field.
3. A change gives the full connector proxy. A change to `inherit` or `none` deletes the kept proxy password.
4. A change by an OpenCelium user who is not the owner follows the kept-credential rules of the connectors-edit spec. The proxy password is not a kept credential.
5. A change resets the test result (connectors-test spec).

**The effective proxy.** It applies to each request of a connector, in this feature only the connector test. The most specific level wins:

1. With `none`, core sends the request without a proxy.
2. With `own`, core sends the request through the proxy of the connector.
3. With `inherit`, core sends the request through the global proxy. Without a global proxy, or for a host of `no-proxy-hosts`, core sends it without a proxy.

A host of a request matches a text of `no-proxy-hosts` when the 2 are equal, not case-sensitive. The text `*.acme.com` matches each host that ends with `.acme.com`. The port does not count.

**The request through a proxy.** These rules apply in the 2 deployment shapes:

1. Core sends an `http` request to the proxy. For an `https` request, the proxy opens a tunnel, and the TLS connection goes to the host of the request.
2. With a proxy username, core gives the proxy username and the proxy password with the basic authentication of HTTP. The connection to the proxy has no TLS.
3. `timeoutSeconds` of the connector also limits the connection to the proxy. For the request of a node with its own `timeoutSeconds` (workflows-run-retry spec), that one applies.
4. The accepted addresses apply to the address of the request, not to the proxy URL (connectors-test spec).
5. When the proxy refuses the request or core cannot connect to it, the result has the reason `proxy` and no status code (connectors-test spec).

**The global proxy and the kept credentials.** The tenant admin changes the global proxy without a kept credential. Thus the tenant admin selects the proxy of each connector with `inherit`. That proxy can read the kept credentials of an `http` request, or with `tlsCertificateCheck` as `false`. An owner who does not accept this sets `none` or an own proxy.

## Acceptance criteria

### The global proxy

- **PRX-01** Given the tenant admin, when that OpenCelium user saves a global proxy, then the settings API must show it.
  1. The proxy password is `****`, and the secret storage of the tenant holds it.
  2. Another OpenCelium user gets 403.
  3. A change with an installation setting gets 400.
- **PRX-02** Given a kept proxy password, when a change gives a new proxy URL without it, then core must change nothing.
  1. The status code is 400.
  2. This also applies to the connector proxy and to its owner.
  3. A change with the same proxy URL keeps the proxy password.

### The connector proxy

- **PRX-03** Given an own proxy with a proxy password, when its owner reads the connector, then `proxy` must show `****`.
  1. The read shows the proxy URL and the proxy username.
  2. A make without `proxy` gives `inherit`.
  3. No response or application log line holds the proxy password.
- **PRX-04** Given `edit`, when an OpenCelium user sets an own proxy, then the change must give each kept credential.
  1. Without them, core keeps nothing and gives 400.
  2. A new proxy URL and a change to `inherit` also count.
  3. The owner gives no kept credential again.
- **PRX-05** Given a stored test result, when the connector proxy changes, then the read must show `not-tested`.

### The connector test

- **PRX-06** Given a global proxy and `inherit`, when a connector test runs, then the request must go through the global proxy.
  1. The proxy gets the proxy username and the proxy password.
  2. An `https` request goes through a tunnel.
- **PRX-07** Given an own proxy and a global proxy, when a test runs, then the own proxy must get the request.
  1. With `none`, no proxy gets the request.
- **PRX-08** Given a host of `no-proxy-hosts`, when a connector test with `inherit` runs, then no proxy must get the request.
  1. `*.acme.com` matches `api.acme.com`.
  2. Without a global proxy, `inherit` uses no proxy.
- **PRX-09** Given a proxy that refuses the request, when a connector test runs, then the result must be `down` with `proxy`.
  1. The status code 407 of the proxy gives `proxy`.
  2. A proxy that core cannot reach also gives `proxy`.

## Out of scope
- The proxy of a workflow and of a raw request node (workflow specs).
- A SOCKS proxy, a proxy URL with `https`, and other proxy authentication, for example NTLM.
- The other requests of core, for example to an LDAP server or the broker.
- A request of a worker in the distributed shape.
- A limit for the proxy URL, for example a private IP address in the cloud mode.
- The tenant admin in the cloud mode. The Service Portal gives it.
- A test of a proxy alone, also at its save.
- The screens of the frontend.

## Decisions that apply
Decisions 3, 7, 9, 13, 14, 15, 16, 19, 20, 22, 23, 24, 25, 30, 31, 33, 36, 40, 41 and 43.

A new decision is necessary for the tenant settings: their collection, their access rule and a change of 1 owner. It closes the open decision on the collection of the tenant settings in the self-host mode. A second new decision is necessary for the proxy levels and the effective proxy. The architect agent drafts the 2 decisions.

The proxy password goes to the proxy without TLS. Thus it depends on the open decision on the encryption of a connection that carries a secret. The proxy URL is 1 more address for the open decision on the addresses that a request of a connector can reach. Core then connects only to the proxy, so a limit must also examine the proxy URL.

## Open questions
1. Must a change of the global proxy reset the test result of each connector with `inherit`? Assumption until the answer comes: no. The settings service gives no change notification, and the result shows the time of the test (assumption).
