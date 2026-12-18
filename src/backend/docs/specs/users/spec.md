# Users

## User story
As an admin of a tenant, I want to manage the OpenCelium users and their roles, so that each person gets the correct permissions.

## Context
The `users` collection holds the OpenCelium users, and the local, LDAP and OIDC login strategies make and read them. No endpoint lists, makes or changes an OpenCelium user, and core has only the role `ADMIN`. The share screens of the invokers and the connectors need a list of the OpenCelium users. Sections 3.4, 6.3 and 6.7 of the architecture document apply.

## Scope
Core gives the management of the OpenCelium users of the current tenant. The feature does these things:

- It gives 2 fixed roles and their permissions.
- An admin lists, makes and changes OpenCelium users. An admin also resets a password or the TOTP data of an OpenCelium user.
- A local OpenCelium user changes its own password and its own email.
- Each OpenCelium user gets a short list of the OpenCelium users for the share screens.
- Only the response that gives a generated password shows a password. No log line shows a password.
- Core writes 1 log line for each change that an admin makes.

The frontend shows a user list and a user form to an admin, and an account screen to each OpenCelium user. The share screens show the short user list.

These terms apply in this specification:

- A **role** gives an OpenCelium user permissions for each resource of 1 kind. An OpenCelium user has 0, 1 or 2 roles. Core has 2 fixed roles:
  1. In the self-host mode, `ADMIN` passes the rules "tenant admin" and "installation admin" (decisions 22, 41). An admin manages the OpenCelium users and the settings, and has each permission of `MEMBER`.
  2. `MEMBER` makes invokers, connectors and workflows.
- An OpenCelium user **without a role** logs in and changes its own account. It uses only the resources that it owns and the resources that an ACL entry gives to it.
- A role is not an access level. An access level gives a permission on 1 resource (decision 41).
- The **last admin** rule: the tenant always keeps 1 unlocked OpenCelium user with the role `ADMIN`, also when 2 changes come at the same time.
- For each request of an admin in this feature, core reads the sender from the database. A deleted sender gets the status code 401. A locked sender or a sender without `ADMIN` gets 403. Thus a lock and a removed role `ADMIN` apply to these requests before the next refresh, the 1 exception to US-05 rule 2.
- A username or an email is **in use** when another OpenCelium user has it as a username or as an email.
- A **username** has 1 to 100 characters, and no whitespace or control character.
- The **password rules**: a password has 12 characters or more, and 72 bytes or less in UTF-8.
- A **generated password** has 20 random characters: the letters A to Z and a to z, and the digits.
- The **user data** of an OpenCelium user is its user ID, username, email, roles, lock state, TOTP state, login strategy and icon fingerprint.
- The **short user list** gives the user ID, the username and the icon fingerprint of each OpenCelium user of the current tenant.

## Acceptance criteria
Each criterion has an ID and the form "Given ..., when ..., then ...".

### The roles

- **US-01** Given an OpenCelium user without a role, when it makes an invoker or a connector, then core must refuse it. These rules apply:
  1. The response has the status code 403.
  2. The roles `ADMIN` and `MEMBER` permit it.
- **US-02** Given an LDAP or OIDC login, when core makes the OpenCelium user, then it must have the role `MEMBER`. A later login does not change the roles.

### The management of the OpenCelium users

- **US-03** Given an admin, when the admin lists the OpenCelium users, then core must return the user data of each. These rules apply:
  1. Each request of US-03 to US-07 needs the rule "tenant admin".
  2. Each other sender gets the status code 403.
- **US-04** Given an admin, when the admin makes an OpenCelium user, then core must return a generated password 1 time. These rules apply:
  1. The default role is `MEMBER`.
  2. A username or an email in use gets the status code 409.
- **US-05** Given an OpenCelium user, when an admin changes its email, roles or lock state, then core must keep the change. These rules apply:
  1. A lock ends each session of the user.
  2. A changed role applies at the next refresh.
  3. The last admin rule applies.
- **US-06** Given a local OpenCelium user, when an admin resets its password, then core must return a generated password 1 time. The reset ends each session of the user.
- **US-07** Given an OpenCelium user with TOTP data, when an admin resets it, then core must delete the TOTP data. The next local login needs only the password.

### The own account

- **US-08** Given a local OpenCelium user, when it changes its password or email, then core must ask for the current password. These rules apply:
  1. A new password follows the password rules and ends other sessions.
  2. Core refuses it with an LDAP or OIDC link, or in the cloud mode.

### The short user list

- **US-09** Given a session JWT, when an OpenCelium user asks for the short user list, then core must return it. The list holds no field for the email, the roles or the lock state.

## Out of scope
- The delete of an OpenCelium user and the move of its invokers and connectors. The users-delete feature gives them.
- Groups of OpenCelium users. An ACL entry gives an access level to 1 OpenCelium user or to all OpenCelium users of the tenant.
- A role that an admin defines, and a third role.
- A map from the groups of an IdP or an LDAP directory to the roles.
- The OpenCelium users of the cloud mode. The Service Portal makes them and gives their roles.
- A password for an OpenCelium user with an OIDC link or an LDAP link. Such a user logs in only at its IdP or its LDAP directory.
- A change of a username.
- An email to an OpenCelium user, a link to set a password, and a reset of a forgotten password by the OpenCelium user.
- A limit on the wrong current passwords of US-08.
- Other data of a person, for example the name, the phone number and the language.

## Decisions that apply
Decisions 7, 10, 13, 15, 16, 18, 19, 21, 22, 23, 27, 34, 35, 36, 41, 42, 46 and 51 of the architecture document.

A new decision is necessary for the 2 roles and their permissions. It closes a part of the open decision "ACL detailed design": the roles other than `ADMIN` and the RBAC table. The architect agent drafts it.

A new decision is necessary for the end of each session of 1 OpenCelium user, at a lock and at a password change. It also gives the rule for the stored sender of a request of an admin, which changes a clause of decision 18. The architect agent drafts it.

A new decision is necessary for the response that shows a generated password. The architect agent drafts it.

## Open questions
1. Must an OpenCelium user change a generated password at the next local login? Assumption until the answer comes: no. The admin gives the generated password to the person through a safe channel (assumption).
2. Can a local OpenCelium user set its own email? Core does not examine an email. With the email-link option, a later OIDC login with that email then links to this OpenCelium user. Assumption until the answer comes: yes, because the email-link option is off by default (assumption).
3. Can each OpenCelium user see each username of the tenant? A username can be the email of the person. Assumption until the answer comes: yes, because the share screens need it (assumption).
4. Do the user list and the short user list have pages? Assumption until the answer comes: no. A tenant has 1,000 OpenCelium users or less (assumption).
5. Must core limit the IdP accounts and the LDAP accounts that get the role `MEMBER`? Assumption until the answer comes: no. The admin limits the accounts at the IdP or with the user search filter (assumption).
