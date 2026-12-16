/**
 * The connectors: the make of a connector from an invoker, with the values of the items of the invoker, the read of 1
 * connector with its masked values, the list of the connectors that an OpenCelium user owns or that are shared with it,
 * with the access level of the user in each entry, and the list of each connector of the tenant for the tenant admin,
 * the change of the fields and of the values of a connector, the delete of 1 connector or of a list of connectors,
 * and the read and the change of the ACL entries of a connector.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Parts</b>:
 * <ul>
 * <li>{@code store}: the make, the read, the list, the change of the fields, the change of the values with the writes
 * of the secrets, the delete of 1 connector or of a list with the delete of its secrets, the stored connectors and the
 * endpoints of the make, the read and the list. It also gives the invoker feature the invoker keys that the connectors
 * use, through the contract of the name {@code invoker::in-use}. It also gives the share service the owner and the
 * ACL entries of a connector, and replaces them, through the contract of the feature {@code share}.</li>
 * <li>{@code edit}: the endpoints of the change of the fields and of the values, the body of each change and the order
 * of its checks: the connector and the access level, the invoker for the values, the revision number, and the body.
 * It also has the endpoints of the delete of 1 connector and of a list, and the body of the delete of a list.</li>
 * <li>{@code access}: the endpoints of the read of the owner and the ACL entries of a connector and of the change of 1
 * ACL entry. Each endpoint makes 1 call of the share service, which holds the rules of a share.</li>
 * <li>{@code values}, {@code ConnectorValues}: the value rules of a make, the merge and the value rules of a change
 * with the rule of a kept credential, the values and the missing items of a read, from the items of the invoker, and
 * the accepted addresses of a connector, from the request URLs of the invoker and the public values: the make sets
 * them, and a change of the values sets them again only when it accepts them.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the error responses, the field errors of a body with their problem
 * codes, the rules of the name, the description and the time limit of a connector with the value type of these 3
 * fields, the read form of a connector, and the limit and the refusal of a request body. It uses the value errors of
 * {@code values} and no other part.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "share", "tenant", "user::username-lookup",
		"invoker::connectors", "invoker::in-use" })
package io.opencelium.core.connector;

import org.springframework.modulith.ApplicationModule;
