# 57. The response to the make of an OpenCelium user and to a password reset shows the generated password 1 time. Core keeps only the password hash

*(Extends decisions 21 and 34. Changes the clause of decision 13 that no API reads a credential back, for a generated password only.)*

*Why:* An admin makes a local OpenCelium user and resets a password, and core sends no email. Thus the admin must get the new password and give it to the person. Core keeps only the password hash, so a second endpoint cannot give the password later without a stored password (decision 13). No API returns a secret value, and a response shows a masked value (decision 13). Thus this response is a second exception, after the 2 responses of TOTP (decision 34). An HTTP client or a proxy can keep a copy of a response, so the response has the header `Cache-Control: no-store`.

- **The 2 responses.** The response to the make of a local OpenCelium user shows the generated password 1 time. The response to a password reset by an admin also shows it 1 time. No other response and no log line shows a password.
- **The form.** The generated password is 1 field of the body of the response. The response has the header `Cache-Control: no-store`.
- **No stored password.** Core keeps only the password hash (decision 21). Core does not give a generated password a second time. For a lost generated password, an admin resets the password again.
- **A random value.** A generated password is a random value and not key material, so it is outside the cryptography rule (decision 21). Its length and its characters are fixed values of the code (decision 13).
- **The clause of decision 13.** This is the second exception to the rule that no API returns a secret value. The 2 responses of TOTP are the first exception (decision 34).
- **The accepted risk.** The admin knows the generated password until the OpenCelium user changes it. Core does not force that change. The design accepts this risk.

*(An email with a link to set a password and a forced change of a generated password are not part of this decision. The first admin of a self-host installation gets the fixed admin password of decision 27.)*
