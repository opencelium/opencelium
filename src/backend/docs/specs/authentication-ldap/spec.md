# Authentication with LDAP

## User story
As an OpenCelium user of a self-host installation, I want to log in with the account of my company LDAP directory, so that I do not need a separate OpenCelium password.

## Context
A company often keeps the accounts of its staff in an LDAP directory, for example Microsoft Active Directory or OpenLDAP. In the self-host mode, LDAP is 1 of the login strategies of core (decision 10). Core examines the password at the LDAP directory, and then it starts the same session as the local login strategy of the authentication feature. Sections 5.2, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Core gives the LDAP login strategy in the self-host mode. The feature does these things:

- An installation admin configures 5 LDAP directories or less through the settings API.
- A person logs in on the login endpoint of the local login strategy, with the username and the password of the LDAP account.
- Core selects the login strategy from the OpenCelium user of the username.
- Core finds or makes the OpenCelium user of an LDAP account, and starts a session.
- No response and no log line shows an LDAP password or the bind password.
- With `ldap`, a person on the network can read the passwords and can act as the LDAP server. Thus `ldap` is an explicit choice of the admin.

The refresh, the logout and the current OpenCelium user are the same as in the authentication feature. AU-02 has 1 exception. The status code 503 (AL-07, AL-10) and the response time can show an OpenCelium user without an LDAP link.

These terms apply in this specification:

- An **LDAP directory** is the service of the customer that keeps the accounts of its staff, for example Microsoft Active Directory or OpenLDAP.
- An **LDAP account** is the entry of 1 person in the LDAP directory. Its **LDAP password** is the password that the LDAP directory examines.
- The **LDAP configuration** is the configuration of 1 LDAP directory in core. It has these items:
  1. The **directory ID**. The admin gives it, and it identifies the LDAP configuration.
  2. 1 or more server URLs. Each LDAP login starts with the first server URL.
  3. The **bind DN** (distinguished name) and the **bind password**. Core uses them to search the LDAP directory.
  4. The user search base and the user search filter. They find the LDAP account of a username. The filter can compare the username, the email or both.
  5. The username attribute and the email attribute of an LDAP account. A new LDAP OpenCelium user gets its username and its email from them.
  6. The **plain-LDAP option**. It permits a server URL with `ldap`, and it is off by default.
- The LDAP configuration also has **advanced items**. An advanced item changes the behaviour of the LDAP login, and it has a default value. When an admin gives no value, core uses the default value. These are the advanced items:
  1. The **timeout**. It is the maximum time that core waits for 1 answer of an LDAP server. It is a whole number of seconds from 1 to 30, and 5 seconds by default. Core refuses a timeout outside this range. When an LDAP server gives no answer in this time, core uses the next server URL.
- An LDAP login waits 30 seconds or less in total for the LDAP servers of all LDAP configurations. After this time, core gives the response of AL-07. The LDAP bind at the save uses the timeout of the change.
- Each core instance handles a maximum of 20 LDAP logins at the same time, and 20 more can wait (AL-10). The 30 seconds of a login start when core handles it. These numbers are not settings.
- An installation has 5 LDAP configurations or less, 1 for each LDAP directory. The copies of 1 LDAP directory are server URLs of 1 LDAP configuration.
- These rules apply to the server URLs:
  1. Core refuses a server URL with `ldap` when the plain-LDAP option is off.
  2. A list with `ldap` and `ldaps` server URLs is not valid.
  3. While a server URL with `ldap` exists, core writes a warning to the application log at each save and at each start.
  4. A server URL has only the scheme, the host and the port. Core refuses a server URL with other parts, for example a DN. A `/` at the end is permitted.
- An **LDAP link** connects 1 LDAP account to 1 OpenCelium user. It holds the directory ID and the DN of the LDAP account. Core makes it at the first LDAP login of the LDAP account.
- An **LDAP OpenCelium user** is an OpenCelium user with an LDAP link. It has no password in core, and only the LDAP login strategy applies to it.
- When an admin changes or removes a directory ID, the LDAP OpenCelium users of that directory ID cannot log in. The old directory ID lets them log in again.
- When an admin deletes an LDAP configuration, its LDAP OpenCelium users stay.
- An **unknown username** is a username or an email of no OpenCelium user (AU-01).

## Acceptance criteria
Each criterion has an ID and the form "Given ..., when ..., then ...".

### The LDAP configuration

- **AL-01** Given the self-host mode, when an installation admin saves the LDAP configuration, then core must keep it. These rules apply:
  1. Each URL uses `ldap` or `ldaps`.
  2. A failed LDAP bind of 1 LDAP configuration stops the save.
  3. Responses mask the bind password.
  4. A new URL must have the bind password.
  5. The user search filter must contain `{0}` for the username.
  6. The list has 5 LDAP configurations or less, and no 2 have the same directory ID.
  7. The user search base must be a DN.

### The login

- **AL-02** Given 1 LDAP account for an unknown username, when the person logs in correctly, then core must start a session. These rules apply:
  1. Core searches the LDAP configurations in the order of the list. Only the first LDAP configuration that finds exactly 1 LDAP account binds.
  2. Core finds the LDAP link from the directory ID and the DN, or it makes an LDAP OpenCelium user with the role `MEMBER`.
- **AL-03** Given an LDAP OpenCelium user, when the person gives the correct LDAP password, then core must start a session. Core binds only with the LDAP account of the LDAP link, at the LDAP configuration of its directory ID. Without that LDAP configuration, core gives the AU-02 response.
- **AL-04** Given no LDAP link, when an OpenCelium user logs in, then core must use only the local login strategy. Core sends no request to the LDAP directory.
- **AL-05** Given a wrong LDAP password, when a person logs in, then core must give the AU-02 response. These rules apply:
  1. Also when each LDAP configuration finds 0 or more than 1 LDAP account, or without an LDAP configuration.
  2. Core sends no empty password to the LDAP directory.
- **AL-06** Given a username with LDAP filter characters, when the person logs in, then core must search for the exact username.
- **AL-07** Given an LDAP configuration without an answer, when an LDAP login fails, then core must give the status code 503. These rules apply:
  1. An LDAP configuration is without an answer when no LDAP server of it answers.
  2. For an unknown username, core skips such an LDAP configuration and searches the next one.
  3. After a refused LDAP bind, core searches the next LDAP configurations, but binds at none of them. Thus the status code does not show which usernames exist.
  4. The response shows no server URL.
- **AL-08** Given a locked LDAP OpenCelium user, when the person logs in, then core must start no session. The same applies when the username or the email of a new OpenCelium user belongs to another OpenCelium user.
- **AL-10** Given 20 LDAP logins at the same time, when another one waits 5 seconds, then it must get 503. These rules apply:
  1. The code is `ldap-busy`. Core sends no request to an LDAP server.
  2. When 1 of the 20 logins ends in time, core handles the other login.
  3. When 20 logins wait already, the next one gets this response immediately.
  4. A login that needs no LDAP server does not wait, for example a local login.

### The deployment mode

- **AL-09** Given the cloud mode, when core starts, then the LDAP login strategy must not be available. Core refuses to save an LDAP configuration.

## Out of scope
- A map from the groups of the LDAP directory to the roles. A new LDAP OpenCelium user has the role `MEMBER`, and an admin changes the roles.
- A request to the LDAP directory at a refresh. When the LDAP directory disables an LDAP account, its session continues until it ends.
- A background task that reads the LDAP accounts, and the removal of an OpenCelium user when the LDAP directory deletes its LDAP account.
- A change of the username or the email of an OpenCelium user at a later LDAP login.
- A change of an LDAP password through core.
- The StartTLS operation.
- A setting for the CA (certificate authority) of an LDAP server. The operator adds a company CA to the trust store of the JVM.
- The TOTP second factor for an LDAP login.
- The OIDC login strategy and the Service Portal login.
- The login page of the frontend and the screen of the LDAP configuration.

## Decisions that apply
Decisions 7, 10, 13, 15, 16, 18, 19, 20, 21, 22, 23, 24, 25, 27, 30 and 55 of the architecture document.

The LDAP configurations have the form of decision 30: a list with at most 5 items, and the directory ID identifies an item. Thus the rule for a kept secret applies to them (AL-01).

A new decision is necessary for a rule of a feature that uses the secret of a change. The LDAP bind at the save is that rule (AL-01). The architect agent drafts it at gate 2.

## Open questions
1. Can the email-link option of an OIDC provider link an OIDC account to an LDAP OpenCelium user? Core does not examine whether a person owns the email of an LDAP account. Assumption until the answer comes: yes, as for each other OpenCelium user with that email (assumption).
