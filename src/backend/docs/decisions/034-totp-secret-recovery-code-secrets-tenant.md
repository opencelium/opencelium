# 34. A TOTP secret and each recovery code are secrets of the tenant. Only `core.secrets` calculates a TOTP code, and 1 response shows each of these secrets 1 time

*(Extends decisions 10, 14, 20, 24 and 33. Changes the clause of decision 13 that no API reads a credential back, for a new TOTP secret and new recovery codes only. Changes the clause of decision 21 on a random value that is not key material, for a TOTP secret only.)*

*Why:* Core must read a TOTP secret to calculate a TOTP code, so core cannot keep only a hash of it. The authenticator app must get the TOTP secret, and the person must get the recovery codes, so 1 response shows each value. The calculation uses the TOTP secret as the key of HMAC-SHA1, and the build rule for cryptography already finds each key type (decisions 21, 29). A recovery code of 10 digits has 10,000,000,000 values, so a person with a copy of the database can try each value against a hash. A ciphertext under the DEK of the tenant gives that person nothing to try, because the root key is outside each database (decision 14). With 10 recovery codes, 1 guess in 1,000,000,000 is correct, compared with 3 in 1,000,000 for a TOTP code, so more digits add no protection.

- **A secret, not key material.** A TOTP secret is a secret of the tenant and not key material. The secret rules of decision 13 apply to it, with the 1 exception of this decision.
- **The storage.** A TOTP secret is 1 secret of the tenant, and each recovery code is 1 secret of the tenant (decisions 20, 33). The DEK of the tenant encrypts each of them (decision 14), and core keeps no hash of them. After core removes a secret reference from the user document, core deletes that secret (decision 30).
- **The user document.** The user document holds the state of TOTP, the secret references, and the last accepted time step. It holds no TOTP secret and no recovery code (decisions 13, 25).
- **The 2 responses.** The setup response shows a new TOTP secret 1 time, as text and in the otpauth URI. The confirm response shows the new recovery codes 1 time. No other response and no log line shows them, and core does not recover a lost value.
- **The calculation of a TOTP code.** The calculation uses a TOTP secret as the key of HMAC-SHA1 (RFC 6238). The cryptography rule applies to this calculation, and only a building block of `core.secrets` does it (decision 21).
- **Other packages.** The package `core.auth` gives a TOTP code to that building block and gets only the result. It gets a TOTP secret only as the text for the setup response.
- **The recovery codes.** A recovery code has 10 digits and 1 use. It is a random value and not a key, so it is outside the cryptography rule (decision 21). The TOTP block limits the wrong recovery codes of an OpenCelium user (decision 35).
- **The plaintext.** Core reads a TOTP secret or a recovery code through the secret provider SPI at the moment of use. It zeroes the bytes after use and keeps no copy (decisions 13, 24).

*(The TOTP challenge, the wrong-code count, and the TOTP block are in decision 35.)*
