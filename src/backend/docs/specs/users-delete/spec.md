# Users delete

## User story
As a tenant admin, I want to delete an OpenCelium user and give the invokers and connectors of that OpenCelium user to a new owner, so that no data of a person who leaves stays and no resource is lost.

## Context
No endpoint deletes an OpenCelium user, and the icons spec and the 2 access specs leave the data of a deleted OpenCelium user out. Each resource with an ACL must have an owner. Sections 3.4, 6.3, 6.6 and 6.7 of the architecture document apply.

## Scope
**The endpoint.** A tenant admin deletes 1 OpenCelium user of the current tenant by its user ID (decision 15). The query parameter `newOwner` gives the user ID of the new owner:

```http
DELETE /api/users/5f3a9c?newOwner=7b21e0
DELETE /api/users/5f3a9c
```

- Only the tenant admin (decision 41) uses the endpoint. Another OpenCelium user gets the status code 403.
- Without `newOwner`, the sender of the request is the new owner.
- The new owner is an OpenCelium user of the current tenant. A locked OpenCelium user can be the new owner.
- An unknown user ID in the path gets the status code 404.
- An unknown new owner, the deleted OpenCelium user as new owner and a delete of the sender get the status code 400. Core then changes nothing.
- A deleted sender gets the status code 401 (USD-09). Thus each tenant keeps 1 tenant admin or more.
- A successful delete gets the status code 204.
- Each delete writes 1 application log line with the usernames of the deleted OpenCelium user, the new owner and the sender.

**What core deletes.**

1. The user document, with its LDAP link and its OIDC links.
2. Each session record. Thus a refresh gets the status code 401 (AU-08).
3. The TOTP secret and the recovery codes in the secret storage.
4. The icon (icons spec).
5. Each ACL entry for the OpenCelium user. An ACL entry for all OpenCelium users stays.

A challenge record of the OpenCelium user ends with its time limit (TOTP spec).

**The move to a new owner.** Each invoker and each connector of the deleted OpenCelium user moves to the new owner:

- Core removes an ACL entry for the new owner, because the owner always has `admin`.
- The new owner gets no access level on the invoker of a moved connector. The connectors-access spec gives the effect.
- The kept-credential rule of the connectors-edit spec applies to the new owner of a moved connector. A change of the values that gives each kept credential ends it.
- The move to the new owner keeps the content, the icon, the test result and the connector session of a resource.

**A name in use.** When the new owner has the name of a moved invoker or connector, core adds `_` and the lowest available number. The upload rule of the invokers spec applies, for example `GitHub_2`. Only a new name gives a new revision number.

**The order.** Core removes the TOTP data from the user document before it deletes the TOTP secret and the recovery codes. Core deletes the user document last. Thus a delete that stops before its end leaves the user ID, and a second delete completes it.

**Each resource with an owner.** The move to a new owner applies to each resource with an ACL (decision 41). This spec gives it for the invokers and the connectors.

**The sender.** Core reads the sender from the database for each request that keeps data for the sender:

1. The make and the upload of an invoker.
2. The make of a connector.
3. The TOTP setup and the set of the icon of the sender.
4. The delete of an OpenCelium user.

A deleted sender gets the status code 401, the same as AU-10. When 2 tenant admins delete each other at the same time, only 1 delete succeeds. Each other request accepts the session JWT until it expires (decision 18).

**The username.** After the delete of an OpenCelium user, the username and the email of the deleted OpenCelium user are available again. A new OpenCelium user with that username gets no access of the deleted OpenCelium user, because each ACL entry holds a user ID. A later LDAP login or OIDC login of the same account makes a new OpenCelium user without resources (authentication-ldap spec, authentication-oidc spec).

**The cloud mode.** In the cloud mode, no OpenCelium user passes the rule "tenant admin". Thus each request gets the status code 403. The Service Portal gives the delete of an OpenCelium user in the cloud mode later.

## Acceptance criteria

### The delete

- **USD-01** Given an OpenCelium user, when a tenant admin deletes it, then the status code must be 204.
  1. A refresh of its session gets 401.
  2. A local login with its username fails, the same as for an unknown username.
  3. 1 application log line shows the delete.
- **USD-02** Given a deleted OpenCelium user, when an OpenCelium user reads its icon, then the status code must be 404.
  1. The secret storage holds no TOTP secret and no recovery code of it.
  2. The `sessions` collection holds no session record of it.
- **USD-03** Given an ACL entry for OpenCelium user B, when B is deleted, then the ACL entries must not show B.
  1. This applies to each invoker and each connector of the tenant.
  2. An ACL entry for all OpenCelium users stays.

### The move

- **USD-04** Given resources of OpenCelium user B, when a tenant admin deletes B with `newOwner` C, then C must own them.
  1. Without `newOwner`, the sender owns them.
  2. Core removes an ACL entry for C.
  3. For a moved connector, C must give each kept credential again.
- **USD-05** Given an invoker name of C, when an invoker with that name moves to C, then core must add `_2`.
  1. A connector name follows the same rule.
  2. A new name gives a new revision number.
  3. Without a new name, the revision number stays.

### A refused delete

- **USD-06** Given an unknown new owner, when a tenant admin deletes OpenCelium user B, then the status code must be 400.
  1. B as new owner also gets 400.
  2. An OpenCelium user of another tenant is unknown.
  3. Core changes nothing.
- **USD-07** Given a tenant admin, when that OpenCelium user deletes itself, then the status code must be 400.
  1. Core changes nothing.
  2. An unknown user ID in the path gets the status code 404.
- **USD-08** Given no tenant admin, when an OpenCelium user deletes another OpenCelium user, then the status code must be 403.
  1. In the self-host mode, the role `ADMIN` passes the rule.
  2. In the cloud mode, each request gets 403.

### The session JWT

- **USD-09** Given a deleted OpenCelium user, when its valid session JWT uploads an invoker, then the status code must be 401.
  1. A make of an invoker or a connector also gets 401.
  2. A set of its icon also gets 401.
  3. A delete of an OpenCelium user gets 401.

## Out of scope
- The list, the make, the change and the lock of an OpenCelium user. The users spec gives them.
- The roles and the groups.
- A move of 1 resource to a new owner by its active owner.
- The delete of an OpenCelium user in the cloud mode. The Service Portal gives it.
- The owners and the ACL entries of a workflow.
- A message to the new owner.
- The usernames in the application log lines from before the delete.
- The return of a deleted OpenCelium user.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 10, 15, 16, 18, 19, 22, 23, 27, 33, 34, 35, 36, 40, 41, 42, 43, 44, 45, 46, 48, 49 and 54.

A new decision is necessary for the delete of an OpenCelium user. It gives the move to a new owner, the order of the writes and the read of the sender. It also gives the kept credentials of a moved connector. The architect agent drafts it.

## Open questions
1. A session JWT of a deleted OpenCelium user stays valid for 15 minutes or less (decision 18). In that time, a deleted tenant admin can change each resource, except the requests of USD-09. Is this risk accepted? Assumption until the answer comes: yes, the same as for a logout (assumption).
2. Does the users spec use the path `/api/users/{id}`? Assumption until the answer comes: yes. If that spec also accepts `me`, `me` names the sender and gets the 400 of USD-07 (assumption).
3. Must the log line of the delete hold the user ID of the deleted OpenCelium user in place of its username? Assumption until the answer comes: the username, the same as the other log lines (assumption).
