package io.opencelium.core.connector.nodes;

import java.util.Collection;
import java.util.Set;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorService;

/**
 * The connectors that an OpenCelium user can use in a node of a workflow. The name {@code connector::workflows} opens
 * only this class to the workflow feature.
 */
@NamedInterface(name = "workflows", propagate = false)
@Service
public final class UsableConnectors {

	private final ConnectorService connectors;

	UsableConnectors(ConnectorService connectors) {
		this.connectors = connectors;
	}

	/**
	 * The connector keys of the list on which the sender has the access level {@code execute} or a higher one. A key
	 * that no connector of the current tenant has, a connector without an access level for the sender and a connector
	 * with only {@code view} are not in the result, so the caller cannot tell these 3 cases apart. The result holds
	 * only connector keys and no other field of a connector. The read is 1 query for all keys.
	 *
	 * @param sender        the OpenCelium user who sends the request
	 * @param connectorKeys the connector keys of the nodes
	 * @return each key of the list with {@code execute} for the sender; empty when there is none
	 */
	public Set<String> keysWithExecute(UserPrincipal sender, Collection<String> connectorKeys) {
		return connectors.keysWithExecute(sender, connectorKeys);
	}

}
