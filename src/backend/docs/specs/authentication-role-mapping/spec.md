# Role mapping at login

## User story
As an installation admin of a self-host installation, I want the groups of the LDAP directory or of the IdP to give the roles of OpenCelium, so that I do not give and remove them by hand.

## Context
A company often keeps the permissions of its staff in the groups of its LDAP directory or of its IdP. Core has the 2 fixed roles `ADMIN` and `MEMBER` (decision 55). An LDAP login or an OIDC login gives `MEMBER` to a new OpenCelium user, and only an admin changes the roles after that. With role mapping, the groups of a person give its roles at each login. A person who leaves a group loses its role at the next login. Sections 3.4, 6.4 and 6.7 of the architecture document apply.

## Scope
Core gives role mapping to the LDAP login strategy and to the OIDC login strategy in the self-host mode. The feature does these things:

- An installation admin configures the role mapping of each LDAP configuration and of each OIDC provider through the settings API.
- At each login of an external OpenCelium user, core sets the roles of the user from its groups.
- The session of the login has these roles.
- An admin cannot change the roles of an OpenCelium user that role mapping manages.
- No response and no log line shows a group of a person. Core keeps no group of a person.

The cloud mode has no LDAP login strategy and no OIDC login strategy (AL-09, AO-09). Thus it has no role mapping.

With role mapping, ARM-04 and ARM-05 are exceptions to US-02 and to rule 2 of AL-02. ARM-08 is an exception to US-05. With `ldap`, a person who acts as the LDAP server can also give the groups, and thus the role `ADMIN`.

These terms apply in this specification:

- A **group** is a group of the LDAP directory or of the IdP.
- An **external OpenCelium user** is an OpenCelium user without a password in core. An LDAP login or an OIDC login makes it.
- The **role map** is a list in each LDAP configuration and in each OIDC provider. Each item of the role map has 1 group and 1 role, `ADMIN` or `MEMBER`. A **mapped group** is a group in the role map. A role map has 50 items or less (assumption).
- An LDAP configuration or an OIDC provider has **role mapping** when it has a role map with 1 item or more, and these fields:
  1. The LDAP configuration: the **group search base** and the **group search filter**. They find the groups of an LDAP account. In the filter, `{0}` is the DN of the LDAP account, for example `(member={0})`.
  2. An OIDC provider: the **group claim**. It is the name of the claim of the ID token that holds the groups of the person, for example `groups`.
- In a criterion about a login, role mapping is the role mapping of the LDAP configuration or of the OIDC provider of that login.
- A **mapped OpenCelium user** is an external OpenCelium user with a link to an LDAP configuration or an OIDC provider with role mapping. The OIDC providers of an OIDC link are the OIDC providers with the issuer of the link.
- These rules give the groups of a person:
  1. For LDAP, each group is the DN of an entry that the **group search** finds. The group search uses the bind DN. 2 DNs are the same group when they name the same entry. Upper case and lower case, and the whitespace around a comma, make no difference. A filter character in the DN of the LDAP account has no effect on the group search.
  2. For OIDC, each text of the group claim is a group, when the claim is a text or a list of texts. A claim of another form, or no claim, gives no group. 2 groups are the same only when the 2 texts are equal.
- The time limit of an LDAP login for the LDAP servers also applies to the group search.

## Acceptance criteria
Each criterion has an ID and the form "Given ..., when ..., then ...".

### The configuration

- **ARM-01** Given role mapping, when an installation admin saves an LDAP configuration or an OIDC provider, then core must keep it.
- **ARM-02** Given 1 of these faults, when an installation admin saves an LDAP configuration, then core must refuse it:
  1. A group search base or filter alone.
  2. A group search base that is not a DN.
  3. A group search filter that is not a filter, or without `{0}`.
- **ARM-03** Given 1 of these faults, when an installation admin saves a role map, then core must refuse it:
  1. A role map without a group search or a group claim, or the opposite.
  2. An LDAP group that is not a DN.
  3. A role other than `ADMIN` or `MEMBER`.

### The login

- **ARM-04** Given role mapping, when an external OpenCelium user logs in, then it must have the roles of its mapped groups. These rules apply:
  1. 2 groups with different roles give the 2 roles.
  2. The login removes each other role.
  3. The first login also applies it.
- **ARM-05** Given role mapping, when a person without a mapped group logs in, then its OpenCelium user must have no role. With 0 groups, core writes 1 warning line with the user ID to the application log.
- **ARM-06** Given a login without role mapping, when it starts a session, then the OpenCelium user must keep its roles. These rules apply:
  1. A new external OpenCelium user gets `MEMBER`.
  2. An OpenCelium user with a password always keeps its roles, also at an OIDC login.
- **ARM-07** Given an LDAP group search that fails, when a person logs in correctly, then core must start no session. The response is that of AU-02 with 1 warning line in the application log, or that of AL-07 when no LDAP server answers.

### The management of the roles

- **ARM-08** Given a mapped OpenCelium user, when an admin changes its roles, then the response must have the status code 409. A change of the email or of the lock state stays possible.
- **ARM-09** Given the last admin rule, when role mapping removes `ADMIN` from the last admin, then that admin must keep `ADMIN`. Core writes 1 warning line with the user ID to the application log.

## Out of scope
- A removal of the roles when an installation admin removes the role mapping. Each external OpenCelium user keeps the roles of its last login, and an admin can change them again.
- A request to the LDAP directory or to the IdP at a refresh. A person who leaves a group keeps its roles until the next login.
- The groups from the userinfo endpoint of the IdP, and an extra scope in the request to the IdP. Thus an IdP that sends the group claim only for an extra scope cannot give groups, for example 1 configuration of Okta.
- A person with too many groups at Microsoft Entra ID. The ID token then has no group claim.
- A group in a group. A group search filter can find these groups, for example `(member:1.2.840.113556.1.4.1941:={0})` of Microsoft Active Directory.
- Role mapping for the Service Portal login. In the cloud mode, the Service Portal gives the roles (decision 55).
- A role that an admin defines, and a role map with regular expressions.
- The screen of the role mapping in the frontend.

## Decisions that apply
Decisions 7, 10, 13, 15, 16, 18, 19, 20, 22 and 23 of the architecture document. Also decisions 24, 27, 29, 30, 31, 32, 36, 41, 51, 55 and 56.

The first admin has a password, so a wrong role mapping does not remove its role `ADMIN` (decision 27).

A new decision is necessary for the roles that a login sets, and for the refused change of the roles of a mapped OpenCelium user. It changes the clauses of decision 55 on the default role and on a later login, for a login with role mapping only. The architect agent drafts it.

A new decision is necessary for a field of an item that holds a list of pairs of a group and a role. The architect agent drafts it.

## Open questions
1. Must core write a line to the application log when a login changes the roles of an OpenCelium user? Assumption until the answer comes: yes, 1 line with the user ID and the new roles, and no group (assumption).
2. The email-link option of an OIDC provider can link an ID token to an LDAP OpenCelium user. Which role mapping applies to that user? Assumption until the answer comes: the role mapping of the login strategy of each login (assumption).
3. Must a person in no group of the role map get no role, or `MEMBER`? Assumption until the answer comes: no role, because the role map gives each role, also `MEMBER` (assumption).
