/**
 * The connectors: the make of a connector from an invoker, with the values of the items of the invoker, the read of 1
 * connector with its masked values, the list of the connectors that an OpenCelium user owns or that are shared with it,
 * the change of the fields and of the values of a connector, and the delete of 1 connector or of a list of
 * connectors.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Parts</b>:
 * <ul>
 * <li>{@code store}: the make, the read, the list, the change of the fields, the change of the values with the writes
 * of the secrets, the delete of 1 connector or of a list with the delete of its secrets, the stored connectors and the
 * endpoints of the make, the read and the list. It also gives the invoker feature the invoker keys that the connectors
 * use, through the contract of the name {@code invoker::in-use}.</li>
 * <li>{@code edit}: the endpoints of the change of the fields and of the values, the body of each change and the order
 * of its checks: the connector and the access level, the invoker for the values, the revision number, and the body.
 * It also has the endpoints of the delete of 1 connector and of a list, and the body of the delete of a list.</li>
 * <li>{@code values}, {@code ConnectorValues}: the value rules of a make, the merge and the value rules of a change
 * with the rule of a kept credential, and the values and the missing items of a read, from the items of the
 * invoker.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code shared} holds the error responses, the field errors of a body with their problem
 * codes, the rules of the name, the description and the time limit of a connector with the value type of these 3
 * fields, the read form of a connector, and the limit and the refusal of a request body. It uses the value errors of
 * {@code values} and no other part.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "tenant", "user::username-lookup",
		"invoker::connectors", "invoker::in-use" })
package io.opencelium.core.connector;

import org.springframework.modulith.ApplicationModule;
