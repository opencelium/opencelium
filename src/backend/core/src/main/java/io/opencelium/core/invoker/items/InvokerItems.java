package io.opencelium.core.invoker.items;

import java.util.List;
import java.util.Optional;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.store.InvokerService;

/**
 * The items of the config of an invoker for the connectors, which give each item a value. The make of a connector
 * gets the items for a user with the access level {@code view} on the invoker, with the default values. The read of a
 * connector gets the items without an access level on the invoker, and without default values. The name
 * {@code invoker::connectors} opens only this class, {@link InvokerItem} and {@link ItemAccess} to the connector
 * feature.
 */
@NamedInterface(name = "connectors", propagate = false)
@Service
public final class InvokerItems {

	private static final String PUBLIC = "public";

	private static final String PROTECTED = "protected";

	private static final String PRIVATE = "private";

	private final InvokerService invokers;

	InvokerItems(InvokerService invokers) {
		this.invokers = invokers;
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
		return invokers.readConfigForView(userId, invokerKey)
			.map(config -> config.stream().map(InvokerItems::of).toList());
	}

	/**
	 * The items of the invoker for the read of a connector, without an access level on the invoker: the reader of a
	 * connector can have no access level on its invoker. Each item gives only its name, its access and its required
	 * flag, and no default value, so the result holds no value and no other part of the invoker.
	 *
	 * @param invokerKey the invoker key of the connector
	 * @return the items of the invoker in the order of the invoker; empty when no invoker of the current tenant has the
	 *         key
	 */
	public List<InvokerItem> itemsForConnectorRead(String invokerKey) {
		return invokers.readConfigWithoutAccessLevel(invokerKey).stream().map(InvokerItems::withoutDefault).toList();
	}

	/**
	 * A private item needs no value from a connector, and only a public item has a default value for it.
	 *
	 * @throws IllegalStateException when the stored access is none of the 3 that the invoker format has
	 */
	private static InvokerItem of(ConfigItem item) {
		InvokerItem withoutDefault = withoutDefault(item);
		String defaultValue = withoutDefault.access() == ItemAccess.PUBLIC && item.value() != null
				? PlaceholderText.withoutEscapes(item.value()) : null;
		return new InvokerItem(withoutDefault.name(), withoutDefault.access(), withoutDefault.required(),
				defaultValue);
	}

	/**
	 * The name, the access and the required flag of an item, and no default value. A missing flag {@code required} is
	 * {@code false}, and a private item is never required.
	 *
	 * @throws IllegalStateException when the stored access is none of the 3 that the invoker format has
	 */
	private static InvokerItem withoutDefault(ConfigItem item) {
		ItemAccess access = switch (item.access()) {
			case PUBLIC -> ItemAccess.PUBLIC;
			case PROTECTED -> ItemAccess.PROTECTED;
			case PRIVATE -> ItemAccess.PRIVATE;
			default -> throw new IllegalStateException("A stored item has no access that the invoker format has.");
		};
		boolean required = access != ItemAccess.PRIVATE && Boolean.TRUE.equals(item.required());
		return new InvokerItem(item.name(), access, required, null);
	}

}
