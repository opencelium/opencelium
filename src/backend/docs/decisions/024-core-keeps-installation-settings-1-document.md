# 24. Core keeps the installation settings in 1 document, and each secret of the installation in 1 document of the `secrets` collection. A secret reference names the owner and the secret ID

*(Extends decisions 13, 14, 17 and 20.)*

*Why:* Decision 20 gives the owner and the database of a setting and of a secret, but not the form of the data. A change of more than 1 setting must change all of them or none, and 1 update of 1 document gives that without a transaction. When each feature declares its own settings, the settings package knows no feature (decision 1). The wrap of the system DEK already uses `system` as the tenant ID, so this value also names the installation as an owner. The `keys` collection holds only wrapped DEKs, so a ciphertext has its own collection (decision 17). Associated data with the owner and the secret ID stops a ciphertext that a person copies to another secret.

- **The settings document.** The `settings` collection has 1 document for the installation settings. The document has 1 field for each value that is different from its default.
- **A change and a reset.** 1 update of the document applies all the changes of a request, or none. A reset removes the field of the setting, and the default applies again.
- **The setting definitions.** A feature declares each of its settings in its own package, as a setting definition. The setting registry collects the setting definitions at the start. A setting key with 2 setting definitions stops the start.
- **The secret reference.** A secret reference has the owner and the secret ID, and it shows no value. The owner is a tenant ID. The reserved value `system` is the owner of each secret of the installation.
- **The secret provider SPI.** The SPI has 3 operations: it keeps a secret, it reads a secret, and it deletes a secret. A read gives the plaintext as bytes, and the caller zeroes the bytes after use.
- **The ciphertext.** The secret storage keeps each secret of the installation as 1 document of the `secrets` collection. The collection is in the database that the yml file names.
- **The associated data.** The associated data of a secret has the owner, the secret ID, and the DEK version. Thus a ciphertext under another secret ID or another owner does not decrypt.

*(The form of a setting with a list of items is in decision 30. The collection of the secrets of a tenant is in decision 33. The change notifications of the settings service and how a change reaches another core instance are on the [open decisions](../architecture.md#open-decisions) list. The document of the tenant settings is in decision 51.)*
