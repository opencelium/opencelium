package io.opencelium.core.connector.nodes;

import java.util.Collection;
import java.util.Map;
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

	/**
	 * The names among the given ones that are public items of the invoker of each connector, for the placeholders in the
	 * expressions of a workflow. The sender needs the access level {@code execute} or a higher one on the connector, and no
	 * access level on its invoker. A name is case-sensitive. A protected item, a private item and a name that no item has
	 * look the same in the result, and the result holds no name that the caller did not give. The read is 1 query for all
	 * connectors and 1 query for all their invokers.
	 *
	 * @param sender               the OpenCelium user who sends the request
	 * @param itemNamesByConnector the item names in the expressions of the nodes of each connector, by connector key
	 * @return the given names that are public items, by connector key, for each connector of the map with {@code execute} for
	 *         the sender; empty names for a connector without a public item among them. A key that no connector of the
	 *         current tenant has and a connector without {@code execute} are not in the map.
	 */
	public Map<String, Set<String>> publicItemsWithExecute(UserPrincipal sender,
			Map<String, Set<String>> itemNamesByConnector) {
		throw new UnsupportedOperationException("not implemented yet");
	}

}
