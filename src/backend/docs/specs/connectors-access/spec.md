# Connectors access

## User story
As an OpenCelium user, I want to share my connectors with other OpenCelium users of my tenant, so that a team can use 1 connector without a copy of its credentials.

## Context
The connectors spec and the connectors-edit spec give access to a connector only to its owner and the tenant admin. A team must use 1 connector in its workflows, but no response shows its credentials. Sections 3.4, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the connectors of the current tenant (decision 15). A session JWT is sufficient for each endpoint, without an RBAC role, except the list with `all=true`.

**The access levels.** An OpenCelium user has 1 access level for each connector. Each access level contains the access level above it in the table:

| Access level | What the OpenCelium user can do |
|---|---|
| `view` | Read the connector in the list and through `GET /api/connectors/{key}`. |
| `execute` | Use the connector: the connector test (connectors-test spec) and a node of a workflow (workflow specs). |
| `edit` | Use the 2 change endpoints of the connectors-edit spec. |
| `delete` | Use the 2 delete endpoints of the connectors-edit spec. |
| `admin` | Use the 2 access endpoints of this spec. |

With `execute`, an OpenCelium user can use a connector, but cannot change the connector.

**The access level of an OpenCelium user** is the highest of these access levels:

1. `admin` for the owner. Nobody can remove it.
2. `admin` for the tenant admin.
3. The access level of the ACL entry for that OpenCelium user.
4. The access level of the ACL entry for all OpenCelium users of the tenant.

Without an access level, the OpenCelium user has no access.

**The ACL entries.** An ACL entry gives 1 access level on 1 connector to 1 OpenCelium user or to all OpenCelium users of the tenant. A change of a connector keeps the owner and the ACL entries.

**The access endpoints.** A connector has the 2 access endpoints of the invokers-access spec, with their rules, their application log line and their response. The connector key is in place of the invoker key, also in the log line. The access levels are the levels of the table above:

```http
PUT /api/connectors/6f1c2a/access   {"user": "ben@acme.com", "level": "execute"}
PUT /api/connectors/6f1c2a/access   {"user": "ben@acme.com", "level": "none"}
PUT /api/connectors/6f1c2a/access   {"everyone": true, "level": "view"}
GET /api/connectors/6f1c2a/access
```

**The credentials.** A share gives no credential. A read shows each kept credential as `****` for each access level (connectors spec). Only a reference to a global variable stays as it is, because it is not a secret (connectors-variables spec). An ACL entry gives no exception to the kept-credential rule of the connectors-edit spec. Thus an OpenCelium user with `edit` or `admin` follows that rule, the same as the tenant admin. Only the owner gives no kept credential again. The users-delete spec gives the exception for a moved connector.

**The invoker.** A share of a connector gives no access level on its invoker. An OpenCelium user with `edit` and no access to the invoker can change the fields of the connector. A change of the values then gets the status code 404 that names the invoker key (connectors-edit spec). This 404 comes before 412 and 428. The read of a connector shows the invoker key and the item names of `values` and `missing`, also without access to the invoker.

**The connector name.** For a change by another OpenCelium user, the connector names of the owner count (connectors spec). Thus the status code 409 can show that the owner has a connector with that connector name, also when the sender cannot read it.

**A refused request.** These rules apply to each endpoint of the connectors:

1. Without access, the status code is 404, the same as for an unknown connector key. Thus the response does not show that the connector exists.
2. With an access level that is too low, the status code is 403 (decision 23).
3. Core examines the access before the header `If-Match`. Thus 404 and 403 come before 412 and 428.
4. A delete of a list examines the access for each connector key first. 404 comes before 403, and the response names the connector key. Core deletes nothing.
5. Core examines the access level again in the write of a change and of a delete. Thus a connector whose access level drops during the request stays as it is. A list delete still deletes the other connectors and gets the status code 204.
6. For a change, a delete and a share, core reads the sender from the database, because the result stays after the session JWT expires. The same applies to a connector test, because it sends the kept credentials:
   - A deleted sender gets the status code 401.
   - A locked sender gets 403, also the owner. Runs of other OpenCelium users can use the connector.
   - Except at a share, a sender who is not the owner and has the role `ADMIN` only in the session JWT also gets 403.
   - At a change and a share, core reads the sender again directly before the write.

**The list.** `GET /api/connectors` gives the connectors of the OpenCelium user. It also gives each connector with an ACL entry for that OpenCelium user or for all OpenCelium users. A list entry also has, in `access`, the access level of the OpenCelium user. 2 list entries can have the same connector name and different owners.

**The tenant admin.** The rule "tenant admin" gives `admin` on each connector of the tenant (decision 41). Thus the connectors of an OpenCelium user who leaves stay available.

- In the self-host mode, an OpenCelium user with the role `ADMIN` passes the rule.
- In the cloud mode, no OpenCelium user passes the rule.
- For the 2 access endpoints, core reads the sender from the database. A deleted sender gets the status code 401. A sender without the stored role `ADMIN` gets no access level from the rule.
- `GET /api/connectors?all=true` gives each connector of the tenant to the tenant admin. Another OpenCelium user gets the status code 403.

## Acceptance criteria

### The share

- **COA-01** Given an ACL entry `edit`, when its OpenCelium user changes the connector fields, then the status code must be 200.
  1. A delete and a share get the status code 403.
  2. The share keeps the revision number.
  3. A connector name of the owner in use gets 409.
- **COA-02** Given an ACL entry, when an OpenCelium user with `admin` sets `none`, then core must remove the ACL entry.
  1. Its OpenCelium user then gets 404.
  2. 1 application log line shows each change, with usernames only.
  3. The owner, an unknown OpenCelium user and `everyone` with `admin` get 400.
- **COA-03** Given an ACL entry `execute`, when its OpenCelium user reads the connector, then the status code must be 200.
  1. Each kept credential is `****`. Only a reference to a global variable stays as it is.
  2. A change and a delete get the status code 403.
  3. The list entry has `execute` in `access`.

### The credentials and the invoker

- **COA-04** Given an ACL entry `admin`, when its OpenCelium user changes a value, then the change must give each kept credential.
  1. Without them, core keeps nothing and gives 400.
  2. This also applies to `edit` and to `tlsCertificateCheck` as `false`.
- **COA-05** Given `edit` and no invoker access, when the OpenCelium user changes the values, then the status code must be 404.
  1. The response names the invoker key.
  2. A change of the fields gets the status code 200.
  3. A read of the invoker gives 404.

### The list

- **COA-06** Given an ACL entry, when its OpenCelium user lists the connectors, then the list must show the connector.
  1. The list entry has the access level in `access`.
  2. An ACL entry for all OpenCelium users gives the same result.
  3. For 2 ACL entries, the higher access level applies.
- **COA-07** Given a tenant admin, when that OpenCelium user sends `GET /api/connectors?all=true`, then the list must show each connector.
  1. In the self-host mode, the role `ADMIN` gives `admin` on each connector.
  2. `all=true` from another OpenCelium user gets the status code 403.

### A refused request

- **COA-08** Given no access to a connector, when a request names it, then the status code must be 404.
  1. The response is the same as for an unknown connector key.
  2. This also applies to the access endpoints.
  3. A change without `If-Match` also gets 404.
- **COA-09** Given `view`, when the OpenCelium user changes, deletes or shares the connector, then the status code must be 403.
  1. Core changes nothing.
  2. A change with an old revision number also gets 403.
  3. A list delete with 1 such connector key deletes nothing and names it.
  4. After a lock, a change, a delete and a share by the owner also get 403. After the unlock, core accepts them.

## Out of scope
- Groups, and an ACL entry for a group.
- A change of the owner of a connector.
- A list or a search of the OpenCelium users.
- A message to an OpenCelium user who gets or loses access.
- The connector test and the use of a connector in a workflow (connectors-test spec, workflow specs).
- The use of a connector when the OpenCelium user has no access level on its invoker (connectors-test spec).
- The effect of a change of the invoker on the address of a kept credential, for example a new URL of an operation (connectors-test spec).
- The access to a connector when a workflow runs (workflow specs).
- The ACL entries of a deleted OpenCelium user.
- The ACL entries of a workflow.
- The move of connectors from an earlier OpenCelium version.
- The role of the tenant admin in the cloud mode. The Service Portal gives it.
- The icon of a connector.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 10, 11, 13, 15, 16, 18, 19, 22, 23, 25, 36, 40, 41 and 43.

The feature closes a part of the open decision "ACL detailed design": the access levels of a connector and their meaning.

A new decision is necessary for the access levels and the read of a connector. The architect agent drafts it. The kept credential of a connector needs the decision that the connectors-edit spec asks for.

## Open questions
None.
