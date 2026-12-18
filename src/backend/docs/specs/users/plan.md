# Users: the plan

## Approach
The user feature of core gets 2 parts: the management by an admin (US-03 to US-07) and the short user list (US-09). The own account (US-08) is a part of the authentication, next to the TOTP endpoints of the own account. The access control gets the roles as a fixed list and 2 permission rules. The rule "member" protects the make of an invoker and a connector (US-01). The rule "tenant admin" with the stored sender protects the management. The LDAP login and the OIDC login give the role `MEMBER` to a new OpenCelium user (US-02). Each write of a user document is 1 conditional update in the user feature. The session part ends the sessions of 1 OpenCelium user through a contract of the user feature. No part is in `common`, `execution` or `worker`, so the 2 deployment shapes get the same behaviour.

## Modules and packages
All code is in `core`, because only core has MongoDB (section 3.1).

| Package | Content |
|---|---|
| `core.user` | Only the API for other features: the contracts of the services that `auth`, `setup`, `share`, `invoker` and `connector` use, the values of their operations, the password rules, the form of an email, and the contract of the end of the sessions. |
| `core.user.store` | The user document, the repository with its conditional updates, the implementations of the root contracts, the last admin rule, the stored sender and the access rule of the icons. The LDAP and OIDC services give the role `MEMBER` (US-02). |
| `core.user.admin` | The endpoints and the service of US-03 to US-07, and the generated password. |
| `core.user.directory` | The endpoint and the service of the short user list (US-09). |
| `core.auth.account` | The endpoints and the service of the own account (US-08). |
| `core.auth.session`, `core.auth.totp` | The end of the sessions and TOTP challenges, and a `sessions` index on the tenant and the OpenCelium user. |
| `core.authz` | The 2 roles, the rule "member", the rule "tenant admin" with the stored sender, and the contract of the stored sender. |
| `core.invoker.store`, `core.connector.store` | The rule "member" on the make endpoints. |

The dependencies keep 1 direction (decision 36): `auth` → `user` → `authz`. The 2 contracts of decisions 3 and 4 keep it (design guide rule 6).

## Decisions

1. **The parts of the user feature.** Where do the management and the short user list go? Options:
   - (a) 2 sub-packages `admin` and `directory`. The root keeps the document and the repository.
   - (b) First a move of the document and the repository into a part `store`, then the 2 parts.
   - (c) A new feature package for the management.

   Recommended: (b), because design guide rule 12 keeps only the API in the root of a feature. The move is a refactoring without behaviour, in its own PR before task 1. The user document leaves the API, so that PR gives values in its place (rule 4). Option (a) breaks rule 12, and option (c) gives the user document a second writer (rule 2).

2. **The place of the own account.** Where does US-08 go? Options: (a) `core.auth.account`; (b) `core.user.account` with a new contract for the session ID. Recommended: (a), because `auth` uses `user`, so the user feature cannot use the authentication. Only the principal of the authentication has the session ID that US-08 keeps. The TOTP endpoints of the own account are also in `core.auth`.

3. **The end of the sessions of 1 OpenCelium user.** How do US-05, US-06 and US-08 end the sessions? Options:
   - (a) A contract of the user feature, and the authentication implements it. It deletes each session record of the OpenCelium user, with 1 session ID as an exception.
   - (b) A time in the user document. A refresh ends each session that started before that time.

   Recommended: (a), because the session record stays the 1 state of a session (decision 18). The refresh gets no second rule, and the contract follows decisions 42 and 47. Core writes the user document first, then ends the sessions. Candidate for section 7.

4. **The stored sender.** Where does core read the sender of a request of an admin from the database? Options:
   - (a) A permission rule of the access control: the rule "tenant admin" with the stored sender. A contract of the access control gives the stored sender, and the user feature implements it.
   - (b) A check at the start of each operation of the management service.

   Recommended: (a), because decision 22 keeps each permission rule in 1 place, and the feature reads no role. The users-delete feature uses the same rule. A deleted sender gets the response of decision 19 with the status code 401. Candidate for section 7, in the record of decision 3.

5. **The last admin rule with 2 changes at the same time.** How does core keep 1 unlocked admin? Options:
   - (a) Core writes the change with 1 conditional update and then counts the unlocked admins. With 0, it undoes its own change with 1 conditional update and refuses the request.
   - (b) A guard document for each tenant, as a lock with a time limit.
   - (c) A MongoDB transaction.

   Recommended: (a), because it needs no new collection and no lock that expires. Of 2 changes at the same time, 1 or 2 get the refusal, and 0 unlocked admins never stays. Option (c) needs a replica set (assumption: the self-host mode accepts a MongoDB server without one). Design guide rule 3 also refuses a transaction over 2 documents.

6. **2 admins that change 1 OpenCelium user at the same time.** Does a change of US-05 have a revision number? Options: (a) no revision number, and a change writes only the fields of its body; (b) the header `If-Match` of decision 40. Recommended: (a), because an OpenCelium user is not a resource with an ACL. The email, the roles and the lock state are independent fields, and the spec has no status code 412 or 428.

7. **The response with a generated password.** How does core give a generated password 1 time (US-04, US-06)? Options:
   - (a) A field of the body of the response to the make and to the reset, with the header `Cache-Control: no-store`.
   - (b) A second endpoint that gives the password 1 time from a stored value.

   Recommended: (a), because core keeps only the password hash (section 3.4). Option (b) keeps a password in the database. Candidate for section 7: an exception to the clause of decision 13 that no API returns a credential.

## Interfaces and contracts

**The roles.** The access control holds `ADMIN` and `MEMBER` as a fixed list. The rule "member" passes a session JWT with 1 of the 2 roles, in the 2 deployment modes. A record of the 2 roles closes a part of the open decision "ACL detailed design".

**The contracts.**
- The stored sender (`core.authz`): the lock state and the roles of 1 OpenCelium user of the current tenant, or no OpenCelium user.
- The end of the sessions (`core.user`): it ends each session and each TOTP challenge of 1 OpenCelium user, or each TOTP challenge and each session except 1.
- The password rules and the form of an email are checks of `core.user`. The password check examines the array of the caller and makes no copy as a text. The admin part and the own account use the same check of the email form. The username rules are a value type of `core.user.admin`. Core zeroes each password array after the hash.

**The endpoints.** The path part `me` names the sender, the same as in the users-delete spec.

| Method and path | Purpose | Permission |
|---|---|---|
| `GET /api/users` | US-03 | "tenant admin" with the stored sender |
| `POST /api/users` | US-04: status code 201 | "tenant admin" with the stored sender |
| `PATCH /api/users/{id}` | US-05 | "tenant admin" with the stored sender |
| `POST /api/users/{id}/password-reset` | US-06 | "tenant admin" with the stored sender |
| `DELETE /api/users/{id}/totp` | US-07: status code 204, also without TOTP data | "tenant admin" with the stored sender |
| `PUT /api/users/me/password` | US-08 | session JWT |
| `PUT /api/users/me/email` | US-08 | session JWT |
| `GET /api/users/short-list` | US-09 | session JWT |

The rule "member" goes on the 2 make endpoints of the invokers and on the make endpoint of the connectors (US-01).

**The error codes.** The code of each endpoint names its error codes (decision 43). The 1 error response with more fields is `invalid-user`, status code 400. Its field `errors` has 1 item for each field of the body that is not valid, with its problem (decision 23).

**The TOTP reset.** The user feature removes the TOTP data with 1 conditional update. Then it deletes the TOTP secret and the recovery codes through the secret provider SPI of `common.secret` (decision 34).

**The log line.** Each change of an admin writes 1 line at the level INFO. The line names the admin and the changed OpenCelium user by user ID, and it names the changed fields. An OIDC username can be an email, so the line has no username. It also has no password, no password hash and no email.

**The collections.** The `users` collection gets no new field. The `sessions` collection gets an index on the tenant and the OpenCelium user.

**The settings and the properties.** None. The password rules, the form of a generated password and the body limits are values of the code (decision 13).

## Test strategy
Each test that touches MongoDB is a full-application test on `MongoIntegrationTest`.

| Criterion | Tests |
|---|---|
| US-01 | A unit test of the rule "member". Full-application tests of the 3 make endpoints without a role, with `MEMBER` and with `ADMIN`. |
| US-02 | Full-application tests of a first and a later login, with `FakeLdapDirectory` and `FakeIdp`. |
| US-03 | A unit test of the rule with the stored sender and a fake contract. Full-application tests of the list, and of a deleted (401), locked (403) or not admin (403) sender. |
| US-04 | Unit tests of the username rules and the generated password. Full-application tests of the make, the default role, the 2 errors 409, and no password in the log. |
| US-05 | Full-application tests of each field. After a lock, the refresh fails. The next refresh shows a changed role. 2 locks of the last 2 admins at the same time leave 1 unlocked admin. |
| US-06 | A full-application test: the new password logs in, the old session ends, and an LDAP user gets 409. |
| US-07 | A full-application test with `TotpFixture`: the next login needs only the password, and the TOTP secrets are deleted. |
| US-08 | A unit test of the password rules. Full-application tests: the wrong current password, the end of the other sessions, and 409 for a link. |
| US-09 | A full-application test: the list has no email, no roles and no lock state. |

The tests use `UserFixture`, `SessionJwtFixture`, `LoginRequests`, `TotpFixture` and a new fixture `UserRequests`.

## Risks
| Risk | How the plan handles it |
|---|---|
| Core stops between the write and the undo of decision 5. The tenant then has no unlocked admin, and the completion runner makes none (decision 27). | The window is 1 count, and the undo writes a warning. An operator unlocks the admin with a MongoDB command. The plan accepts this risk. |
| The end of the sessions fails after the write of the user document. | A refresh refuses a locked OpenCelium user (decision 18). After a new password, core writes a warning, and a second change ends the sessions. |
| An LDAP or OIDC OpenCelium user of an older login has no role, and a later login gives none (US-02). | Such an OpenCelium user gets 403 on a make until an admin gives it `MEMBER` (US-05). |
| A session JWT of a locked OpenCelium user stays valid until it expires (decision 18). | The requests of an admin read the stored sender. The users-delete spec accepts the same risk. |
| An upload with replace of an invoker is on a make endpoint, so it needs the rule "member". | An OpenCelium user without a role changes an invoker through the change endpoint, with Edit (decision 41). |
| The admin knows a generated password until the OpenCelium user changes it. | The spec accepts this risk. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 3.4 of the architecture document shows the new parts. Section 7 has the records of decisions 3, 4 and 7 and of the 2 roles.
- `docs/security/README.md` and the LDAP and OIDC specs give the role `MEMBER` to a new OpenCelium user.
