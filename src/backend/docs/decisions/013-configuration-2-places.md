# 13. Configuration is in 2 places: the yml file or the database

*Why:* The legacy platform kept all configuration in `application.yml`. Each change meant shell access and a restart. The `/application-config` yml-editor endpoint was a temporary solution for this. It is not ported.

- **The yml file holds only what the application must have to start.** The list is small on purpose. A change means a restart. Standard Spring properties keep their standard names. `opencelium.*` holds only values that Spring has no concept of.
- **All other values are database settings.** They can be changed at runtime through `GET/PATCH /api/settings` (the path rule: decision 19).
- **Credentials are database values with 2 more rules.** They are encrypted through the secret provider SPI. The default is a Mongo storage with AES-256-GCM, a new IV for each secret, and key versions. The master key is found outside the yml file and the database (decision 14). No API can read a credential back. Domain documents hold a secret reference. The value is decrypted only at the moment of use. It is not cached in plaintext.
- The build checks of [6.9](../architecture.md#69-build-checks) enforce this.

*(The master-key clause is in decision 14. The path rule of the REST API is in decision 19. The env file of a bootstrap secret is in decision 26. The response that shows a new TOTP secret or new recovery codes is in decision 34. The response that shows a generated password is in decision 57. The response that shows the access key of a webhook is in the workflows-webhooks spec. The response that shows a signature key of a webhook is in the workflows-webhooks-signed spec. The placement questions and the examples are in [6.4 Configuration placement](../architecture.md#64-configuration-placement).)*
