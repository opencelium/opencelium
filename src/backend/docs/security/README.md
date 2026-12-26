# Authentication flows

The login flows of the backend, as sequence diagrams. The rules behind them are in [architecture.md, section 6.7](../architecture.md#67-authentication-and-authorization) and in decision 10.

Common to all flows: authentication produces a verified principal (identity, tenant ID, groups). Core always issues its own session JWT and refresh token, which carry the tenant ID. IdP and portal tokens do not reach the frontend. After a redirect login, the frontend gets a login code and exchanges it for the 2 tokens (decision 28).

## Self-hosted: direct flow

Core is the OIDC client against any IdP (Authorization Code + PKCE). The users, the tenant, the account linking, and the invites are in the local database of core.

```mermaid
sequenceDiagram
    autonumber
    participant U as User (Browser)
    participant FE as Frontend
    participant BE as Backend (OIDC client, owns users + tenantID in local DB)
    participant G as Google / Apple

    Note over U,G: SELF-HOST DEPLOYMENT — Direct flow (no Service Portal)

    U->>FE: Click "Login with Google"
    Note over FE: Make a random login verifier and keep it<br/>Send only its SHA-256 hash
    FE->>BE: GET /api/auth/oidc/{provider-id}/login (+ hash of the login verifier)
    Note over BE: Keep a login record: state, nonce,<br/>PKCE verifier, hash of the login verifier
    BE-->>U: 302 Redirect to Google authorize URL (state + nonce + PKCE)
    U->>G: Login on accounts.google.com (user enters credentials at Google only)
    G-->>U: 302 Redirect to Backend callback (+ code)
    U->>BE: GET /api/auth/oidc/{provider-id}/callback?code=...
    Note over BE: Read and delete the login record (1 use)
    BE->>G: Exchange code for token (server-to-server)
    G-->>BE: Google ID token (sub, email)
    Note over BE: Validate signature via Google JWKS<br/>Map (google, sub) → user in LOCAL DB<br/>Resolve/assign tenantID locally<br/>(account linking, invites live here)
    Note over BE: Start the session
    BE-->>U: 302 Redirect to /login/oidc#35;code=... (login code)
    U->>FE: Open /login/oidc (the login code stays after the #35;)
    FE->>BE: POST /api/auth/login-code (bearer login code + login verifier)
    BE-->>FE: Session JWT + refresh token (each holds the tenant ID)
    FE-->>U: Logged in, tenant context set
```

## Self-hosted: local login with TOTP

A local OpenCelium user has a password in core. When the user has TOTP on, the correct password gives a TOTP challenge and no token. The TOTP challenge and a TOTP code give the 2 tokens. A user without TOTP gets the 2 tokens from the first request.

```mermaid
sequenceDiagram
    autonumber
    participant U as User (Browser)
    participant FE as Frontend
    participant BE as Backend (local login strategy, owns users + TOTP data in local DB)

    Note over U,BE: SELF-HOST DEPLOYMENT — Local login with TOTP on

    U->>FE: Enter username + password in OC login form
    FE->>BE: POST /api/auth (username + password)
    Note over BE: Compare the password with the password hash<br/>A wrong password gets the same error as without TOTP<br/>TOTP is on: keep a challenge record (hash of the<br/>TOTP challenge, user ID, end after 5 minutes)
    BE-->>FE: TOTP challenge (no session JWT, no refresh token)
    FE-->>U: Ask for the TOTP code
    U->>FE: Enter the TOTP code of the authenticator app
    FE->>BE: POST /api/auth/totp/login (TOTP challenge + TOTP code)
    Note over BE: Find the challenge record by the hash<br/>Compare the TOTP code with the TOTP secret<br/>Accept each TOTP code 1 time<br/>Delete the challenge record (1 use)<br/>Start the session
    BE-->>FE: Session JWT + refresh token (each holds the tenant ID)
    FE-->>U: Logged in, tenant context set

    Note over U,BE: A wrong TOTP code gets the status code 401 and keeps the TOTP challenge.<br/>An unknown, used or ended TOTP challenge also gets the status code 401.<br/>In that case the frontend starts the login again with the password.
```

## Self-hosted: LDAP login

An LDAP OpenCelium user has no password in core: the LDAP directory examines the LDAP password. Core selects the login strategy from the OpenCelium user of the name:

- An unknown username and an LDAP OpenCelium user get the LDAP login strategy.
- Each other OpenCelium user gets only the local login strategy. Core sends no request to the LDAP directory.

The LDAP login strategy reads the LDAP configuration at each LDAP login. For an LDAP OpenCelium user, core binds only with the DN of its LDAP link.

```mermaid
sequenceDiagram
    autonumber
    participant U as User (Browser)
    participant FE as Frontend
    participant BE as Backend (LDAP login strategy, owns users + LDAP links in local DB)
    participant L as LDAP directory

    Note over U,L: SELF-HOST DEPLOYMENT — LDAP login

    U->>FE: Enter username + LDAP password in OC login form
    FE->>BE: POST /api/auth (username + password)
    Note over BE: Find the OpenCelium user of the name<br/>A user without an LDAP link: local login strategy only<br/>Read the LDAP configuration
    alt Unknown username
        BE->>L: LDAP bind with the bind DN + bind password
        L-->>BE: Bind accepted
        BE->>L: Search below the user search base with the user search filter<br/>(the username is only a value in the filter)
        L-->>BE: Exactly 1 LDAP account (DN, username, email)
        BE->>L: LDAP bind with the DN of the LDAP account + LDAP password
        L-->>BE: Bind accepted
        Note over BE: Find the user with the LDAP link of the DN<br/>If no user has the LDAP link, make an LDAP OpenCelium user<br/>with the role MEMBER and without a password
    else LDAP OpenCelium user
        BE->>L: LDAP bind with the DN of the LDAP link + LDAP password (no search)
        L-->>BE: Bind accepted
    end
    Note over BE: Start the session
    BE-->>FE: Session JWT + refresh token (each holds the tenant ID)
    FE-->>U: Logged in, tenant context set

    Note over U,L: A wrong LDAP password gets the status code 401 with invalid-credentials.<br/>0 or more than 1 LDAP account, an empty password and no LDAP configuration get the same response.<br/>Core sends no empty password to the LDAP directory.<br/>Without an LDAP configuration, core sends no request to the LDAP directory.<br/>If the LDAP server refuses the bind DN or the search, the response is also invalid-credentials.<br/>The same applies when the user search base or the user search filter is not valid.<br/>In that case, core writes a warning without a value to the application log.<br/>If no LDAP server answers, the response is the status code 503 with ldap-unavailable and no server URL.<br/>If the login gets no place because too many LDAP logins wait, the response is 503 with ldap-busy.
```

## Cloud: redirect flow (brokered)

The Service Portal is the OIDC OP. It authenticates the users itself (portal-native credentials) or brokers Google and Apple. Core trusts only the portal issuer and keeps a non-authoritative shadow user row.

```mermaid
sequenceDiagram
    autonumber
    participant U as User (Browser)
    participant FE as Frontend
    participant BE as Backend
    participant SP as Service Portal (OIDC OP, owns users + tenantID)
    participant G as Google / Apple

    Note over U,G: CLOUD DEPLOYMENT — Brokered flow (SP owns the user)

    U->>FE: Click "Login with Google"
    Note over FE: Make a random login verifier and keep it<br/>Send only its SHA-256 hash
    FE->>BE: Start the portal login (+ idp hint, + hash of the login verifier)
    BE-->>U: 302 Redirect to SP authorize URL (+idp hint)
    U->>SP: GET /authorize
    SP-->>U: 302 Redirect to Google
    U->>G: Login on accounts.google.com (user enters credentials at Google only)
    G-->>U: 302 Redirect to SP callback (+ code)
    U->>SP: GET /callback?code=...
    SP->>G: Exchange code for token (server-to-server)
    G-->>SP: Google ID token (sub, email)
    Note over SP: Map (google, sub) → local user<br/>Resolve tenantID<br/>(account linking, invites live here)
    SP-->>U: 302 Redirect to Backend callback (+ SP's own code)
    U->>BE: Callback of the portal login (+ SP's own code)
    BE->>SP: Exchange code for token (server-to-server)
    SP-->>BE: SP ID/access token { sub, tenant_id, email }
    Note over BE: Validate signature via SP JWKS<br/>Trust ONLY SP issuer<br/>Shadow user row (non-authoritative)
    Note over BE: Start the session in the tenant of the token
    BE-->>U: 302 Redirect to the frontend (+ login code after the #35;)
    U->>FE: Open the frontend (the login code stays after the #35;)
    FE->>BE: POST /api/auth/login-code (bearer login code + login verifier)
    BE-->>FE: Session JWT + refresh token (each holds the tenant ID)
    FE-->>U: Logged in, tenant context set
```

## Cloud: credential flow (portal-native accounts only)

The user enters a user name and a password in the OpenCelium login form. Core exchanges them at the authentication API of the portal for the token and the claims. Brokered-IdP users have no portal password and use the redirect flow instead.

```mermaid
sequenceDiagram
    autonumber
    participant U as User (Browser)
    participant FE as Frontend
    participant BE as Backend
    participant SP as Service Portal (OIDC OP, owns users + tenantID)

    Note over U,SP: CLOUD DEPLOYMENT — Credential flow (portal-native accounts only)

    U->>FE: Enter username + password in OC login form
    FE->>BE: POST /api/auth (credentials)
    BE->>SP: Exchange credentials at SP auth API (server-to-server)
    Note over SP: Validate credentials<br/>Map → local user<br/>Resolve tenantID
    SP-->>BE: SP access token { sub, tenant_id, email }
    Note over BE: Password forwarded only, never stored or logged<br/>Validate signature via SP JWKS<br/>Trust ONLY SP issuer<br/>Shadow user row (non-authoritative)
    BE-->>FE: Session JWT + refresh token (each holds the tenant ID)
    FE-->>U: Logged in, tenant context set

    Note over U,SP: Brokered-IdP users (Google/Apple) have no portal password —<br/>they use the redirect flow instead
```
