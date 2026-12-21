# 30. A setting can hold a list of items, and each item can hold 1 secret. The settings document keeps the list in 1 field, with a secret reference in each item

*(Extends decisions 13, 20 and 24.)*

*Why:* An installation can have more than 1 OIDC provider, each with a client secret, and decision 24 gives a secret setting only 1 secret. Setting keys for each item limit the number of items, and endpoints of the feature add a second path next to the settings API. A list in 1 field of the settings document changes all its items or none in 1 update, without a transaction (decision 24). A read shows a masked value for each secret, so a client that sends a read back must not replace a secret with the mask. An item thus needs an ID that does not change, so that core finds the secret that the item keeps. When an item keeps its secret and gets a new address, core sends the secret to that address, which is against decision 13.

- **The list.** A setting definition can declare a list of items as the value of its setting. It names the fields of an item, the ID field, and at most 1 secret field. The settings package knows no feature (decision 24).
- **The rule of the feature.** A setting definition can have a rule of its feature for a valid value. The settings service applies the rule before it changes the settings document.
- **The database value.** The settings document keeps the list in the field of its setting key. Each item keeps a secret reference in its secret field, and the secret storage keeps the ciphertext (decision 24).
- **A change.** A change gives the full list. 1 update of the settings document applies the change, or it changes nothing (decision 24).
- **The masked value.** A read and the response to a change show a masked value for the secret of each item. A change that gives the masked value as a secret is not valid. No API gives the plaintext or the secret reference (decision 13).
- **A kept secret.** An item of a change without a secret keeps the secret of the item with the same ID. An item with a new address for its secret must give the secret again, for example an OIDC provider with a new issuer URL. Thus core sends a kept secret only to the address of that secret (decision 13).
- **A removed secret.** After the update, core deletes the secret of each removed item and each replaced secret. A reset of the setting deletes the secret of each item.
- **The read of a feature.** A feature reads its setting only through the settings service (decision 13). The settings service gives the feature each item with its secret reference, and never the plaintext. The feature reads the plaintext through the secret provider SPI at the moment of use, and it zeroes the bytes after use (decision 24).
- **The first list.** The first setting with a list is `oidc.providers`, an installation setting. Each client secret of the setting is a secret of the installation (decision 20).

*(A field with a list of texts and the default of a field are in decision 31. The rule of a feature that sends the secret of a change is in decision 32. A list setting of a tenant, and a secret that must have another field of its item, are in decision 51. A field with a list of sub-items is in decision 58. The change notifications of the settings service stay on the [open decisions](../architecture.md#open-decisions) list.)*
