# 21. The cryptography rule of the build applies to key material. A password hash and a random value that is not a key are outside the rule

*(Extends decisions 13 and 17.)*

*Why:* [6.9](../architecture.md#69-build-checks) keeps cryptography in `core.secrets`, but no section says what the rule examines. A build rule must have an exact limit, or it stops code that the design accepts. The users block keeps the password hash and generates passwords ([3.4](../architecture.md#34-level-2-core)), and a session gets random IDs (decision 18). None of them uses a key. Decision 17 uses the rule to keep each key out of the other packages. The glossary ties the cryptography of core to its key material.

- **What the rule examines.** The rule applies to code that uses key material: to encrypt, decrypt, wrap, unwrap, sign, or examine a signature. Only `core.secrets` holds key material and does these operations.
- **The password hash.** A password hash is outside the rule. The users block makes the hash, and an admin login compares the password of an OpenCelium user with it.
- **Random values.** A random value that is not key material is outside the rule. Examples are a generated password, a session ID and a token ID.
- **Other packages.** For an operation with key material, a package calls a building block of `core.secrets`. It holds no key (decision 17).

*(A public key of an IdP is in decision 29. The calculation of a TOTP code with a TOTP secret, and of the signature of a call with a signature key, is in decision 34.)*
