# Authentication with TOTP

## User story
As a local OpenCelium user of a self-host installation, I want to add a TOTP second factor to my login, so that a copied password alone does not open my account.

## Context
The local login strategy of the authentication feature has 1 factor, the password. When a person gets a copy of the password, that person can start a session. Decision 10 makes TOTP a layer on the local login strategy. Sections 5.2, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Core gives an optional TOTP second factor to each local OpenCelium user in the self-host mode. The feature does these things:

- A local OpenCelium user turns on TOTP with an authenticator app, and turns it off again.
- When TOTP is on, a login with the correct password gives a TOTP challenge and no session.
- The HTTP client completes the login with a TOTP code or with a recovery code.
- Each request of the feature applies to the TOTP data of the current OpenCelium user only.
- Only the setup response shows the TOTP secret, and only the confirm response shows the recovery codes.
- No log line shows a TOTP secret, a TOTP code or a recovery code.

The refresh, the logout and the session times are the same as in the authentication feature. A refresh needs no TOTP code.

These terms apply in this specification:

- A **local OpenCelium user** has a password in core and no OIDC link or LDAP link.
- **TOTP** (time-based one-time password, RFC 6238) is a second factor. The **authenticator app** of the person calculates a TOTP code from the TOTP secret and the time.
- A **TOTP code** has 6 digits and changes each 30 seconds, with SHA-1. Core accepts the code of the current time step and of the 1 time step before and after it. Core accepts each TOTP code 1 time for an OpenCelium user, and a used TOTP code is a wrong TOTP code.
- The **TOTP setup** starts with a new TOTP secret. It ends when the OpenCelium user confirms it with a correct TOTP code.
- The **otpauth URI** holds the TOTP secret, the username and the issuer `OpenCelium` in the `otpauth://totp/` form. The frontend shows it as a QR code.
- A **recovery code** replaces a TOTP code when the person does not have the authenticator app. Each recovery code has 10 digits and 1 use.
- The **TOTP data** of an OpenCelium user is its TOTP secret and its recovery codes.
- A **TOTP challenge** is a value that core gives after a correct password when TOTP is on. The HTTP client gives it back with the TOTP code.
- The **TOTP block** stops the login of 1 OpenCelium user after too many wrong codes. These rules apply:
  1. The installation setting `totp.max-wrong-codes` gives the limit. Its default is 5, and a valid value is 1 to 10.
  2. Each wrong TOTP code or recovery code of the OpenCelium user counts, in each TOTP challenge and in each request to turn off TOTP. A correct code sets the count to 0.
  3. At the limit, core refuses each code of that OpenCelium user for 15 minutes, with the status code 429. The wrong code that reaches the limit also gets 429, and the count is 0 after the 15 minutes.
  4. The open sessions of the OpenCelium user continue.

## Acceptance criteria
Each criterion has an ID and the form "Given ..., when ..., then ...".

### The TOTP setup

- **AT-01** Given a local OpenCelium user without TOTP, when the user starts the setup, then core must return a TOTP secret. These rules apply:
  1. The response also holds the otpauth URI.
  2. A second setup replaces an unconfirmed TOTP secret.
  3. Core refuses the setup when TOTP is on.
- **AT-02** Given a TOTP setup, when the user confirms it with a correct TOTP code, then core must turn on TOTP. These rules apply:
  1. The response holds 10 recovery codes. No other response shows them.
  2. A wrong TOTP code keeps TOTP off.

### The login

- **AT-03** Given TOTP on, when an OpenCelium user logs in with the correct password, then core must start no session. These rules apply:
  1. The response holds a TOTP challenge and no session JWT or refresh token.
  2. A wrong password gets the response of AU-02.
- **AT-04** Given a TOTP challenge, when the HTTP client gives a correct TOTP code, then core must start a session. These rules apply:
  1. The response holds the session JWT and the refresh token.
  2. Core starts no session for a locked OpenCelium user.
  3. The TOTP challenge stops.
- **AT-05** Given a TOTP challenge, when the HTTP client gives a wrong TOTP code, then core must start no session. These rules apply:
  1. The response has the status code 401.
  2. A TOTP challenge stops after 5 minutes.
  3. The wrong code counts for the TOTP block.
- **AT-06** Given a TOTP challenge, when the HTTP client gives an unused recovery code, then core must start a session. A used recovery code gets the response of AT-05.

### The end of TOTP

- **AT-07** Given TOTP on, when an OpenCelium user turns it off, then core must delete the TOTP data. These rules apply:
  1. The request needs the password, and a TOTP code or a recovery code.
  2. A wrong value keeps TOTP on.

### The OpenCelium users without TOTP

- **AT-08** Given an OpenCelium user with an OIDC link, when the user starts the setup, then core must refuse it. The same applies to an LDAP link and to each OpenCelium user in the cloud mode.
- **AT-09** Given TOTP on, when the HTTP client asks for the current OpenCelium user, then the response must show TOTP on.

## Out of scope
- TOTP for the LDAP login strategy, the OIDC login strategy and the Service Portal login. An IdP and the Service Portal give their own second factor.
- A setting that makes TOTP mandatory for each OpenCelium user or for the admins.
- A reset of the TOTP data of an OpenCelium user by an admin. The user-management feature gives it.
- New recovery codes while TOTP is on. The OpenCelium user turns TOTP off and on again.
- Other second factors, for example WebAuthn, SMS or a code in an email.
- A rule that lets a browser skip the TOTP code at a later login.
- The end of the other sessions of an OpenCelium user when TOTP changes.
- The setup screen with the QR code and the TOTP step of the login page of the frontend.

## Decisions that apply
Decisions 10, 13, 14, 15, 16, 18, 19, 20, 21, 22, 23, 24, 25 and 29 of the architecture document.

A new decision is necessary for the TOTP challenge: its form, and the place of the state between the password and the TOTP code. Each core instance must complete the login. The architect agent drafts it.

A new decision is necessary for the TOTP secret. Core must read its plaintext to calculate a TOTP code, so a hash is not possible. Decisions 14 and 20 give the key: the DEK of the tenant. The decision permits the 1 display of the TOTP secret in the setup response (decision 13). It also says if the cryptography rule of decision 21 applies to the calculation of a TOTP code. The architect agent drafts it.

The feature closes the open decision on the collection of the secrets of a tenant, for the secrets only. The architect agent drafts it.

## Open questions
1. Must the TOTP setup and its confirmation ask for the password? Assumption until the answer comes: no, a valid session JWT is sufficient. A person with a copied session JWT can then turn on TOTP with an authenticator app of that person and keep the recovery codes. The OpenCelium user cannot log in until an admin resets the TOTP data (assumption).
