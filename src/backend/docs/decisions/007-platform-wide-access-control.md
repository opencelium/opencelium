# 7. Platform-wide access control: RBAC and ACLs for each resource

*Why:* Role checks alone are not precise enough. "Share this one workflow with that one colleague" must not make a new role necessary.

- **RBAC** (component × action) is the general layer. **Each resource** (workflow, connector, invoker, data-store entry) also has an ACL: subject, permission, this resource.
- **First increment: ACLs on connectors and workflows.** The ACL is kept on each resource document. It is enforced in Mongo queries, REST, the scheduler, and WebSocket topic subscriptions. Execution logs use the ACL of the workflow.
- **Permission model:** grants to users and groups. Levels: View, Execute, Edit, Delete, Admin. RBAC roles give the defaults. ACL entries change them for one resource. The creator gets Admin and can give Admin to others.
- Enforcement is in core (API access) **and** in the execution engine (resolution of parameters and credentials at runtime, identical on the 2 transports). Thus the ACL model itself belongs in `common`.

*(The first resource with an ACL, the stored form of an ACL entry, and the access levels of an invoker are in decision 41. The access levels of a connector and the access level Execute are in decision 48. The roles, the RBAC layer and the defaults that a role gives are in decision 55. The global variable as a resource with an ACL, and its access levels, are in decision 63. The access levels of a workflow, and the access levels that a run uses, are in decision 70. The other parts of the detailed design are on the [open decisions](../architecture.md#open-decisions) list.)*
