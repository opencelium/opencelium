package io.opencelium.core.invoker.items;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.Request;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.invoker.store.InvokerService;
import io.opencelium.core.invoker.store.InvokerTestSource;

/**
 * The items of the config of an invoker for the connectors, which give each item a value. The make of a connector gets
 * the items for a user with the access level {@code view} on the invoker, with the default values. The make and the
 * change of the values get them together with the URL of each request, from 1 read of the invoker. The read of a
 * connector gets the items without an access level on the invoker, and without default values. The check of the
 * placeholders of a workflow gets the items of a list of invokers in the same way, for 1 invoker
 * at a time. A connector test gets the test operation, the authentication steps, the items with the encode, the
 * lifetime and the text of each private item, and the revision number of the invoker, also without an access level on
 * the invoker. The read and the list of connectors get the revision numbers of a list of invokers, also without an
 * access level on the invoker, to show the result of a test only while its invoker has not changed. The name
 * {@code invoker::connectors} opens only this class, {@link InvokerItem}, {@link InvokerParts},
 * {@link InvokerRunParts}, {@link InvokerTestParts} and {@link ItemAccess} to the connector feature.
 * <p>
 * The start of a run gets the items, the authentication steps and the operations that the nodes name, from 1 read of an
 * invoker and without an access level on it.
 */
@NamedInterface(name = "connectors", propagate = false)
@Service
public final class InvokerItems {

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
	 * The items of the invoker and the URL of each of its requests for an OpenCelium user with the access level
	 * {@code view} or higher on it. The items are those of {@link #itemsForView}. The read of the invoker is 1 read, so
	 * the items and the URLs are of the same version of the invoker.
	 *
	 * @param reader     the OpenCelium user who sends the request
	 * @param invokerKey the invoker key
	 * @return the items and the request URLs of the invoker; nothing when no invoker of the current tenant has the key
	 *         and when the user has no access level on the invoker, so that the caller cannot tell the 2 cases apart
	 * @throws IllegalStateException when the stored access of an item is none of the 3 that the invoker format has
	 */
	public Optional<InvokerParts> partsForView(UserPrincipal reader, String invokerKey) {
		return invokers.readForView(reader, invokerKey).map(found -> partsOf(found.invoker()));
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
		return withoutDefaults(invokers.readConfigWithoutAccessLevel(invokerKey));
	}

	/**
	 * The items of the invokers with these invoker keys, without an access level on the invoker: the sender of a workflow
	 * has the access level {@code execute} on a connector and can have none on its invoker. Each item gives only its name,
	 * its access and its required flag, and no default value, so the result holds no value and no other part of an
	 * invoker. Only the check of the placeholders in the expressions of a workflow may use it. The read is 1 query for all
	 * keys. The action gets 1 invoker at a time, because the items of all invokers together can be too large for the
	 * memory, so it must keep only what it needs of them.
	 *
	 * @param invokerKeys the invoker keys of the connectors
	 * @param action      gets the invoker key and the items of each invoker among the keys, the items in the order of the
	 *                    invoker; it gets nothing for a key that no invoker of the current tenant has
	 * @throws IllegalStateException when the stored access of an item is none of the 3 that the invoker format has; the
	 *                               action can have got other invokers before
	 */
	public void forEachWithoutAccessLevel(Collection<String> invokerKeys,
			BiConsumer<String, List<InvokerItem>> action) {
		invokers.forEachConfigWithoutAccessLevel(invokerKeys,
				(invokerKey, config) -> action.accept(invokerKey, withoutDefaults(config)));
	}

	/**
	 * The parts of the invoker for a connector test, without an access level on the invoker: the sender of a test has
	 * the access level {@code execute} on the connector and can have none on its invoker. The result holds the test
	 * operation with its request and its responses, the authentication steps, the items without default values, the
	 * encode, the lifetime and the text of each private item, which give its value to the request and the time that a
	 * kept value of a step item stays valid, and the revision number of the invoker, and no other operation. Only the
	 * connector test may use it.
	 *
	 * @param invokerKey the invoker key of the connector
	 * @return the parts of the invoker; nothing when no invoker of the current tenant has the key
	 * @throws IllegalStateException when the stored access of an item is none of the 3 that the invoker format has
	 */
	public Optional<InvokerTestParts> testPartsWithoutAccessLevel(String invokerKey) {
		return invokers.readTestSourceWithoutAccessLevel(invokerKey).map(InvokerItems::testPartsOf);
	}

	/**
	 * The parts of the invoker of a connector for a run, without an access level on the invoker: the owner of the workflow
	 * has the access level {@code execute} on the connector and can have none on its invoker. Only the start of a run may
	 * use it.
	 *
	 * @param invokerKey   the invoker key of the connector
	 * @param operationIds the IDs of the operations that the nodes of the connectors of this invoker name
	 * @return the parts of the invoker, from 1 read; without an item, a step and an operation when no invoker of the
	 *         current tenant has the key
	 * @throws IllegalStateException when the stored access of an item is none of the 3 that the invoker format has
	 */
	public InvokerRunParts runPartsWithoutAccessLevel(String invokerKey, Set<String> operationIds) {
		Optional<Invoker> invoker = invokers.readForRunWithoutAccessLevel(invokerKey);
		List<ConfigItem> config = invoker.map(Invoker::config).orElse(List.of());
		Map<String, Operation> named = new HashMap<>();
		invoker.map(Invoker::operations)
			.orElse(List.of())
			.stream()
			.filter(operation -> operationIds.contains(operation.id()))
			.flatMap(operation -> RunOperation.of(operation).stream())
			.forEach(operation -> named.put(operation.id(), operation));
		return new InvokerRunParts(withoutDefaults(config), config.stream().map(InvokerItems::forRequest).toList(),
				invoker.map(Invoker::authentication).orElse(List.of()), named);
	}

	/**
	 * The revision numbers of the invokers with these invoker keys, without an access level on the invoker: the reader
	 * of a connector has an access level on the connector and can have none on its invoker. Each change of the content
	 * of an invoker adds 1 to its revision number, and a change of an ACL entry does not. The result holds the revision
	 * number and no other part of the invoker, so that the connector feature can only compare it with the revision
	 * number of a test. The read is 1 query for all keys.
	 *
	 * @param invokerKeys the invoker keys of the connectors
	 * @return the revision number of each invoker among the keys, by invoker key; a key that no invoker of the current
	 *         tenant has is not in the map
	 */
	public Map<String, Long> revisionsWithoutAccessLevel(Collection<String> invokerKeys) {
		return invokers.readRevisionsWithoutAccessLevel(invokerKeys);
	}

	private static InvokerTestParts testPartsOf(InvokerTestSource source) {
		return new InvokerTestParts(withoutDefaults(source.config()),
				source.config().stream().map(InvokerItems::forRequest).toList(), source.authentication(),
				source.test(), source.revision());
	}

	/**
	 * The name and the access of an item in the form of the invoker format, and for a private item also its encode, its
	 * lifetime and its text, which give the value of the item and the time that a kept value of a step item stays valid.
	 * A public or a protected item gets no default value and no other field.
	 *
	 * @throws IllegalStateException when the stored access is none of the 3 that the invoker format has
	 */
	private static ConfigItem forRequest(ConfigItem item) {
		if (ItemAccess.of(item.access()) == ItemAccess.PRIVATE) {
			return new ConfigItem(item.name(), item.access(), null, item.encode(), item.lifetime(), item.value());
		}
		return new ConfigItem(item.name(), item.access(), null, null, null, null);
	}

	private static InvokerParts partsOf(Invoker invoker) {
		List<ConfigItem> config = invoker.config() == null ? List.of() : invoker.config();
		List<String> requestUrls = Stream.concat(urlsOf(invoker.authentication()), urlsOf(invoker.operations()))
			.toList();
		return new InvokerParts(config.stream().map(InvokerItems::of).toList(), requestUrls);
	}

	/** The URL of each request of the list in its order; a list or a request that the file lacks gives none. */
	private static Stream<String> urlsOf(List<Operation> operations) {
		if (operations == null) {
			return Stream.empty();
		}
		return operations.stream()
			.map(Operation::request)
			.filter(Objects::nonNull)
			.map(Request::url)
			.filter(Objects::nonNull);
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

	private static List<InvokerItem> withoutDefaults(List<ConfigItem> config) {
		return config.stream().map(InvokerItems::withoutDefault).toList();
	}

	/**
	 * The name, the access and the required flag of an item, and no default value. A missing flag {@code required} is
	 * {@code false}, and a private item is never required.
	 *
	 * @throws IllegalStateException when the stored access is none of the 3 that the invoker format has
	 */
	private static InvokerItem withoutDefault(ConfigItem item) {
		ItemAccess access = ItemAccess.of(item.access());
		boolean required = access != ItemAccess.PRIVATE && Boolean.TRUE.equals(item.required());
		return new InvokerItem(item.name(), access, required, null);
	}

}
