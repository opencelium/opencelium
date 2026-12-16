# Proxy: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(settings): keep the global proxy as a tenant setting
- **Criteria:** PRX-01, PRX-02 (the tests of sub-items 1 and 3 for the global proxy)
- **Read:** plan: Modules and packages, Interfaces and contracts, decisions 1, 2, 3; architecture: 3.4, 6.4, 6.9, decisions 20, 22, 23, 24, 30, 31, 33, 41, 43
- **Function:** The settings API shows and changes the global proxy of the current tenant for the tenant admin. The PR adds records 51 and 52, and it closes the open decision on the collection of the tenant settings.
- **Tests:** SettingsServiceTest (unit), ProxySettingRuleTest (unit, core.proxy), TenantSettingsTest (full application, core.settings), GlobalProxySettingTest (full application, core.proxy)
- **Hand test:** 1. Log in as the admin. 2. Send `PATCH /api/settings` with a proxy URL, a proxy username and a proxy password. 3. Send `GET /api/settings`: `proxy.servers` shows the proxy password as `****`. 4. Send a new proxy URL without the proxy password. 5. The response is 400, and a read shows the old proxy URL.
- **Size:** approximately 450 lines. Above 400: the tenant settings have no user without `proxy.servers`, so no seam of the plan gives a part that a person can hand-test.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(connectors): set an own proxy or no proxy on a connector
- **Criteria:** PRX-02 (the test of sub-item 2), PRX-03, PRX-04, PRX-05
- **Read:** plan: Interfaces and contracts, Test strategy, decision 1; architecture: 3.4, decisions 40, 45, 46, 49
- **Function:** The make, the read and the change of the values of a connector have the field `proxy`, with the proxy password in the secret storage. A change of the connector proxy follows the kept-credential rule and resets the test result.
- **Tests:** ConnectorProxyRulesTest (unit, core.connector), ConnectorProxyTest (full application), ConnectorProxyAccessTest (full application)
- **Hand test:** 1. Make a connector without `proxy`, then read it: `proxy` shows `inherit`. 2. Change the values with an own proxy, a proxy username and a proxy password. 3. Read the connector: the proxy password shows `****`. 4. As an OpenCelium user with `edit`, set a new proxy URL without the kept credentials. 5. The response is 400.
- **Size:** approximately 400 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(connectors): send a connector test through the effective proxy
- **Criteria:** PRX-06, PRX-07, PRX-08, PRX-09
- **Read:** plan: Approach, Interfaces and contracts, Test strategy, Risks, decisions 4, 5, 6; architecture: 3.3, 6.8, decisions 3, 13, 49, 50
- **Function:** A connector test goes through the own proxy or the global proxy, or without a proxy, by the effective proxy. A refused proxy gives `down` with `proxy`.
- **Tests:** RequestClientProxyTest (unit, test proxy), ProxyAddressTest (unit, execution.request), ConnectorTestProxyTest (full application, test proxy)
- **Hand test:** 1. Start an HTTP proxy with a proxy username on port 3128, for example tinyproxy. 2. Set it as the global proxy. 3. Test a connector with `inherit` and an `https` URL. 4. The proxy log shows the tunnel, and the result is `ok`. 5. Set a wrong proxy password and test again: `down` with `proxy`.
- **Size:** approximately 350 lines
- **Depends on:** task 2, and the refactoring PR that moves the request client to Apache HttpClient 5 (plan: Interfaces and contracts)
- **Status:** open
