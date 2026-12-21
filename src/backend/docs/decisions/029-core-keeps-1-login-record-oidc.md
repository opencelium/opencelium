# 29. Core keeps 1 login record for each OIDC login, as a tenant document. A public key of an IdP is not key material

*(Extends decisions 10, 15, 16, 21 and 25.)*

*Why:* Until the IdP answers, core must keep the state, the nonce and the PKCE verifier of a login. A server session is against decision 18, and a signed value in the browser cannot refuse a second answer and shows the PKCE verifier. A document in the database lets each core instance complete the login, and a read with a delete gives the record 1 use. The self-host mode binds `self-host-tenant` also on an open endpoint (decision 15), so the record is a tenant document without a new exception to [6.9](../architecture.md#69-build-checks). The PKCE verifier gives no access without the code of the IdP and the client secret, so the record holds no secret (decision 13). The build rule for cryptography finds each key type, and a public key of an IdP is not a key of core (decision 21).

- **The login record.** Core keeps 1 login record for each OIDC login in the `oidc_logins` collection, as a tenant document (decision 16). The record holds the state, the nonce, the PKCE verifier, the provider ID, and the hash of the login verifier (decision 28).
- **No secret.** The record holds no token and no code of the IdP, and it holds no client secret. The PKCE verifier gives no access without the code of the IdP and the client secret.
- **1 use.** When the IdP answers, core reads and deletes the record in 1 operation of the tenant-document access (decision 15). Thus each core instance can complete the login, and a second answer finds no record.
- **The life of a login record.** A TTL index deletes the record of a login that the person does not complete. Core also refuses an answer of the IdP after that time. The time is a fixed value, not a bootstrap value and not a runtime setting (decision 13).
- **The tenant.** In the self-host mode, the open endpoints of the login run with the current tenant `self-host-tenant` (decision 15). The OIDC login strategy is not available in the cloud mode (decision 10).
- **Random values.** The state, the nonce, the PKCE verifier, and the login verifier are random values and not key material. A hash of such a value uses no key. Thus they are outside the cryptography rule (decision 21).
- **The public key of an IdP.** A public key of an IdP is not key material, because core does not find or generate it for its own cryptography. The OIDC client examines the signature of an ID token with that key. The OIDC client signs nothing, encrypts nothing, and holds no key of core (decision 17).
- **The 1 building block.** Only the OIDC client of `core.auth.oidc` examines a signature outside `core.secrets`, and only with a public key of an IdP.

*(The login record of a Service Portal login is on the [open decisions](../architecture.md#open-decisions) list. The database of the indexes of a tenant collection in the cloud mode is also on that list.)*
