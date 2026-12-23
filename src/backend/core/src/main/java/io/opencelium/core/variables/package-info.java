/**
 * The global variables: a value with a name that the workflows of a tenant can use. A global variable is a resource
 * with an ACL, and its name is unique in the tenant.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Endpoints:</b> {@code store.GlobalVariableController}: the make and the read of a global variable, and the list.
 * {@code edit.GlobalVariableEditController}: the change and the delete of a global variable.
 * {@code access.GlobalVariableAccessController}: the read of the owner and the ACL entries of a global variable, and the
 * change of 1 ACL entry.
 * <p>
 * <b>Parts</b>:
 * <ul>
 * <li>{@code store}: the make, the read, the list, the write of a change and the delete, the stored global variables
 * with their index, and the access level that each operation needs. The document keeps the value in the stored form of
 * the name {@code tenant::json}. The value of a secret global variable is 1 secret of the tenant, and the document keeps
 * only its secret ID. It also gives the share service the owner and the ACL entries of a global variable, and replaces
 * them, through the contract of the feature {@code share}. {@code GlobalVariableMove} implements the contract of the name
 * {@code user::owned-resources}: it gives the global variables of a deleted OpenCelium user to a new owner, and removes
 * the ACL entries for that OpenCelium user.</li>
 * <li>{@code edit}: the change with the order of its checks, and the endpoints of the change and of the delete. It uses
 * {@code store}.</li>
 * <li>{@code access}: the endpoints of the access. Each endpoint makes 1 call of the share service, which holds the rules
 * of a share, with the service of {@code store} as the shared resource.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the reader of the JSON body of a request with its size limit, the
 * rules of the fields of a global variable, the read form and the error responses. It uses no part, and it takes the
 * rules of a number and of a text that the database keeps from the name {@code tenant::json}, and the form of an address
 * from the module {@code execution}, which gives the address of the URL of a request.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "share", "tenant", "tenant::json",
		"user::owned-resources", "user::username-lookup" })
package io.opencelium.core.variables;

import org.springframework.modulith.ApplicationModule;
