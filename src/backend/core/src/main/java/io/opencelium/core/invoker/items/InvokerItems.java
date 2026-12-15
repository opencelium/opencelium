package io.opencelium.core.invoker.items;

import java.util.List;
import java.util.Optional;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/**
 * The items of the config of an invoker for the connectors, which give each item a value. The name
 * {@code invoker::connectors} opens only this class, {@link InvokerItem} and {@link ItemAccess} to the connector
 * feature.
 */
@NamedInterface(name = "connectors", propagate = false)
@Service
public final class InvokerItems {

	InvokerItems() {
	}

	/**
	 * The items of the invoker for an OpenCelium user with the access level {@code view} or higher on it, in the order
	 * of the invoker. A public item gives its default value without its escapes.
	 *
	 * @param userId     the ID of the OpenCelium user who sends the request
	 * @param invokerKey the invoker key
	 * @return the items of the invoker; nothing when no invoker of the current tenant has the key and when the user has
	 *         no access level on the invoker, so that the caller cannot tell the 2 cases apart
	 */
	public Optional<List<InvokerItem>> itemsForView(String userId, String invokerKey) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
