# 33. Core keeps each secret of a tenant in 1 document of the `tenant_secrets` collection, as a tenant document. The wrapped DEK of a tenant is a tenant document of the `keys` collection

*(Extends decisions 14, 15, 16, 17, 20, 24 and 25.)*

*Why:* Decision 24 gives a collection to the secrets of the installation, but no decision gives one to the secrets of a tenant. With 1 secret provider for the 2 owners, a feature uses the same SPI for each secret. The building block for the secrets of the installation reads the `secrets` collection without a tenant (decision 20). In 1 collection for the 2 owners, its permit also passes the secrets of a tenant (decision 25). The start checks already read the `keys` collection without a tenant and take each document as a wrapped DEK (decisions 14, 17). Thus the DEK of a tenant in that collection needs no new exception to [6.9](../architecture.md#69-build-checks), and the wrap keeps the 2 owners apart.

- **1 secret provider.** 1 secret provider keeps the secrets of the 2 owners. It selects the collection from the owner of the secret reference (decision 24). The secret provider SPI does not change.
- **The collection of each owner.** The secrets of the owner `system` stay in the `secrets` collection (decision 24). Each secret of a tenant is 1 document of the `tenant_secrets` collection. The `tenant_secrets` collection holds only tenant documents.
- **The tenant-document access.** The secret storage reads, writes, and deletes a secret of a tenant only through the tenant-document access (decisions 15, 16). Thus the secret is in the database of its tenant, and it does not exist for another tenant.
- **The DEK of a tenant.** Core makes the DEK of a tenant at the first secret of that tenant (decision 14). The wrapped DEK is a tenant document of the `keys` collection, on the tenant-document access.
- **1 collection for the wrapped DEKs of the 2 owners.** In the self-host mode, the `keys` collection of the 1 database holds the wrapped system DEK and the wrapped DEK of `self-host-tenant` (decision 17). The wrap authenticates the tenant ID, so a wrapped DEK of 1 owner does not unwrap for another owner (decision 14).
- **1 DEK for all core instances.** A unique index accepts only 1 DEK of a tenant for each version. When the index does not accept the DEK of a core instance, that instance reads the DEK in the collection (decision 17).
- **The build rules.** The secret storage and the DEK access each have a part for the data of the installation. Of these 2 building blocks, only those parts are outside the rule for the tenant documents (decision 25). The 3 exceptions of [6.9](../architecture.md#69-build-checks) do not change: the start checks already read the `keys` collection without a tenant.

*(The TOTP secret and the recovery codes are in decision 34. The collection of the tenant settings is in decision 51. The database of the indexes of a tenant collection in the cloud mode is in decision 83.)*
