# Invokers access

## User story
As an OpenCelium user, I want to share my invokers with other OpenCelium users of my tenant, so that a team can use and change 1 invoker together.

## Context
The invokers spec and the invokers-edit spec give the upload, the read, the change and the delete of an invoker. Without a share, each OpenCelium user must upload a copy of an invoker. When an OpenCelium user leaves the company, the invokers of that OpenCelium user must stay available to the tenant. Sections 3.4, 6.3 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the invokers of the current tenant (decision 15).

**The access levels.** An OpenCelium user has 1 access level for each invoker. Each access level contains the access level above it in the table:

| Access level | What the OpenCelium user can do |
|---|---|
| `view` | Read the invoker in the list, through `GET /api/invokers/{key}`, the download and the icon of the invoker (icons spec). A connector of the OpenCelium user can use the invoker (connectors spec). |
| `edit` | Use the 3 change endpoints (invokers-edit spec). Set and remove the icon (icons spec). |
| `delete` | Use the 2 delete endpoints of the invokers-edit spec. |
| `admin` | Use the 2 access endpoints of this spec. |

An invoker has no access level Execute, because only a connector and a workflow run.

**The access level of an OpenCelium user** is the highest of these access levels:

1. `admin` for the owner. Nobody can remove it.
2. `admin` for the tenant admin.
3. The access level of the ACL entry for that OpenCelium user.
4. The access level of the ACL entry for all OpenCelium users of the tenant.

Without an access level, the OpenCelium user has no access.

**The ACL entries.** An ACL entry gives 1 access level on 1 invoker to 1 OpenCelium user or to all OpenCelium users of the tenant. An invoker has 1 ACL entry or less for each OpenCelium user, and 1 or less for all OpenCelium users. A change and an upload with `replace=true` keep the owner and the ACL entries. An upload replaces only an invoker of the sender.

**The access endpoints.**

```http
PUT /api/invokers/8c2f1a/access   {"user": "ben@acme.com", "level": "edit"}
PUT /api/invokers/8c2f1a/access   {"user": "ben@acme.com", "level": "none"}
PUT /api/invokers/8c2f1a/access   {"everyone": true, "level": "view"}
GET /api/invokers/8c2f1a/access
```

- A `PUT` request sets 1 ACL entry. The level `none` removes it. The removal of an ACL entry that does not exist changes nothing.
- The field `user` holds the username or the email of 1 OpenCelium user of the current tenant. The username is case-sensitive. The email is not case-sensitive.
- `"everyone": true` names all OpenCelium users of the tenant. Their access level is `delete` or lower, so that `admin` stays with named OpenCelium users.
- A body has `user` or `everyone`, not the 2. It has 1 access level of the table or `none`. Another body gets the status code 400.
- Core refuses an ACL entry for the owner and for an unknown OpenCelium user. It also refuses a username of 1 OpenCelium user that is the email of another. The status code is 400, with a fixed message.
- A `PUT` request does not use the header `If-Match` and does not change the revision number, because the content of the invoker stays the same.
- Each `PUT` request that changes an ACL entry writes 1 application log line. The line has the invoker key, the new access level and the username of the sender. It also has the username of the ACL entry or `everyone`.

The response to the 2 access endpoints has the status code 200 and this form. An ACL entry shows only the username.

```json
{ "owner": "anna",
  "entries": [ { "everyone": true, "level": "view" }, { "user": "ben", "level": "edit" } ] }
```

**A refused request.** These rules apply to each endpoint of the invokers:

1. Without access, the status code is 404, the same as for an unknown invoker key. Thus the response does not show that the invoker exists.
2. With an access level that is too low, the status code is 403 (decision 23).
3. Core examines the access before the header `If-Match`. Thus 404 and 403 come before 412 and 428.
4. A delete of a list examines the access for each invoker key first. 404 comes before 403, and the response names the invoker key. Core deletes nothing.
5. Core examines the access level again in the write of a change and of a delete. Thus an invoker whose access level drops during the request stays as it is. A list delete still deletes the other invokers and gets the status code 204.
6. For a change, a delete and a share, core reads the sender from the database, because the result stays after the session JWT expires:
   - A deleted sender gets the status code 401.
   - A locked sender gets 403, also the owner. Runs of other OpenCelium users can use the invoker.
   - Except at a share, a sender who is not the owner and has the role `ADMIN` only in the session JWT also gets 403.
   - At a change and a share, core reads the sender again directly before the write.

**The list.** `GET /api/invokers` gives the invokers of the OpenCelium user. It also gives each invoker with an ACL entry for that OpenCelium user or for all OpenCelium users. 2 items can have the same invoker name and different owners.

**The tenant admin.** The rule "tenant admin" gives `admin` on each invoker of the tenant. Thus the invokers of an OpenCelium user who leaves stay available.

- In the self-host mode, an OpenCelium user with the role `ADMIN` passes the rule.
- In the cloud mode, no OpenCelium user passes the rule.
- For the 2 access endpoints, core reads the sender from the database. A deleted sender gets the status code 401. A locked sender and a sender without the stored role `ADMIN` get no access level from the rule.
- `GET /api/invokers?all=true` gives each invoker of the tenant to the tenant admin. Another OpenCelium user gets the status code 403.
- The download with `{"all": true}` gives the invokers of the list without `all=true`.

**The content.** A share gives the full content of the invoker, also each default value. Credentials belong to a connector, never to an invoker.

## Acceptance criteria

### The share

- **IVA-01** Given an ACL entry `edit`, when its OpenCelium user changes the invoker, then the status code must be 200.
  1. A delete and a share get the status code 403.
  2. The share does not change the revision number.
  3. 1 application log line shows the share, with usernames only.
- **IVA-02** Given an ACL entry, when an OpenCelium user with `admin` sets `none`, then core must remove the ACL entry.
  1. Its OpenCelium user then gets the status code 404.
  2. An `admin` can remove another `admin`.
  3. An ACL entry for the owner gets the status code 400.
- **IVA-03** Given `everyone` with `view`, when an OpenCelium user reads the invoker, then the status code must be 200.
  1. This also applies to an OpenCelium user that core adds later.
  2. `everyone` with `admin` gets the status code 400.
  3. For 2 ACL entries, the higher access level applies.
- **IVA-04** Given an unknown username or email, when an ACL entry names it, then the status code must be 400.
  1. An OpenCelium user of another tenant is unknown.
  2. The username is case-sensitive, and the email is not.
  3. A locked OpenCelium user gets the ACL entry.

### The list

- **IVA-05** Given an ACL entry, when its OpenCelium user lists the invokers, then the list must show the invoker.
  1. The item has the owner and the access level in `access`.
  2. An ACL entry for all OpenCelium users gives the same result.

### A refused request

- **IVA-06** Given no access to an invoker, when a request names it, then the status code must be 404.
  1. The response is the same as for an unknown invoker key.
  2. This also applies to the access endpoints.
  3. A change without `If-Match` also gets 404.
- **IVA-07** Given `view`, when the OpenCelium user changes, deletes or shares the invoker, then the status code must be 403.
  1. Core changes nothing.
  2. A change with an old revision number also gets 403.
  3. A list delete with 1 such invoker key deletes nothing and names it.
  4. A change or a delete of 1 invoker also gets 403 when the access level drops during the request.
  5. After a lock, a change, a delete and a share by the owner also get 403. After the unlock, core accepts them.

### The tenant admin

- **IVA-08** Given a tenant admin, when that OpenCelium user sends `GET /api/invokers?all=true`, then the list must show each invoker.
  1. In the self-host mode, the role `ADMIN` gives `admin` on each invoker.
  2. Without `all=true`, IVA-05 applies.
  3. `all=true` from another OpenCelium user gets the status code 403.

### The ACL entries

- **IVA-09** Given ACL entries, when an OpenCelium user with `admin` reads them, then the response must show them and the owner.
  1. An ACL entry shows only the username.
  2. The access levels `view`, `edit` and `delete` get the status code 403.

## Out of scope
- Groups, and an ACL entry for a group.
- A change of the owner of an invoker.
- A list or a search of the OpenCelium users.
- A message to an OpenCelium user who gets or loses access.
- The connectors of an OpenCelium user who loses access. The connectors-edit spec and the connectors-test spec give it.
- A change by an OpenCelium user with `edit` to an invoker that a connector of another OpenCelium user uses. The connector can then send its credentials to a new URL. The connectors-test spec gives it.
- The ACL entries of a deleted OpenCelium user.
- The ACL entries of connectors and workflows.
- The migration tool. It gives each migrated invoker an owner and gives `view` to all OpenCelium users of the tenant.
- The role of the tenant admin in the cloud mode. The Service Portal gives it.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 10, 11, 15, 16, 18, 19, 22, 23 and 25 of the architecture document.

The feature closes a part of the open decision "ACL detailed design": the access levels of an invoker and their meaning.

A new decision is necessary for the ACL entries of an invoker and the rule "tenant admin". The architect agent drafts it.

## Open questions
1. Which RBAC role do the endpoints of this feature need? Assumption until the answer comes: none, a session JWT is sufficient (assumption).
