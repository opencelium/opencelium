# 83. The tenant-document access makes the indexes of a collection in the database of each tenant

*Why:* In the cloud mode, each tenant has its own database (decision 11). A unique index in another database protects nothing.

- **The indexes.** A feature declares the indexes of its tenant collection. The tenant-document access makes them in the database of the current tenant, before the first operation of the process on that collection. The self-host mode uses the same path.
- **A failure.** If the tenant-document access cannot make an index, the operation stops.
- **Rejected.** The Service Portal makes the indexes: each new index then needs a change of the Service Portal. Core makes them at its start: many tenants make the start slow, and a later tenant has no index.
- **Accepted risk.** The first operation on a large collection waits for a new index.
