package io.opencelium.core.connector.store;

import java.util.Collection;
import java.util.Set;

import org.springframework.stereotype.Component;

import io.opencelium.core.invoker.use.InvokerUse;

/**
 * The invoker keys that the connectors of the current tenant use, for the delete of an invoker. A connector of each
 * owner counts, and the result gives no other field of a connector.
 */
@Component
final class ConnectorInvokerUse implements InvokerUse {

	private final ConnectorRepository connectors;

	/** @param connectors the connectors of the current tenant */
	ConnectorInvokerUse(ConnectorRepository connectors) {
		this.connectors = connectors;
	}

	@Override
	public Set<String> keysInUse(Collection<String> invokerKeys) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
