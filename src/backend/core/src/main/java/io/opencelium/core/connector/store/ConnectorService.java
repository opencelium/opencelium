package io.opencelium.core.connector.store;

import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.user.UsernameLookup;

/** The connectors of an OpenCelium user: the make of a connector from an invoker. */
@Service
final class ConnectorService {

	private final InvokerItems invokerItems;

	private final ConnectorValues values;

	private final SecretProvider secrets;

	private final ConnectorRepository connectors;

	private final UsernameLookup users;

	ConnectorService(InvokerItems invokerItems, ConnectorValues values, SecretProvider secrets,
			ConnectorRepository connectors, UsernameLookup users) {
		this.invokerItems = invokerItems;
		this.values = values;
		this.secrets = secrets;
		this.connectors = connectors;
		this.users = users;
	}

	/**
	 * Makes a new connector of the owner. Core examines the body against the body table and the values against the
	 * value rules, and 1 result names each field and each item that breaks a rule. When the field {@code invoker}
	 * breaks a rule, core reads no invoker and examines no value. When the field {@code values} is neither a JSON
	 * object nor {@code null}, core examines no value. A JSON {@code null} in an optional field means that the body
	 * does not give the field, and in a necessary field that the field is missing.
	 *
	 * @param owner the OpenCelium user who makes the connector; its owner
	 * @param body  the body of the make, not examined yet
	 * @return what the make did
	 */
	MakeResult make(UserPrincipal owner, MakeBody body) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
