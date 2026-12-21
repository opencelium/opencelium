# 16. The repositories are in the package of their feature, on the tenant-document access

*(Extends decision 1.)*

*Why:* A shared persistence package makes each feature depend on it, and it grows with each feature. The features share only the tenant limit, and the tenant-document access of decision 15 holds that limit in 1 place. A feature package that owns its repository stays self-contained, as decision 1 intends.

- A repository of a tenant document is in the core package of its feature, for example the user repository in `core.user`.
- Each operation of such a repository goes through the tenant-document access of `core.tenant` (decision 15). A repository has no query without the tenant limit. The build rule of [6.9](../architecture.md#69-build-checks) enforces this.
- The repositories of the admin marker and of the wrapped DEKs are also in their feature packages. The 3 operations of the start that are outside the tenant-document access are in [6.9](../architecture.md#69-build-checks).
