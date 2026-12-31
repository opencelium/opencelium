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
 * A method without an access level is for a user with a right on a connector, a workflow or a global variable, who can
 * have none on the invoker. So no response may show a full request or the text of a private item that it gives.
 */
@NamedInterface(name = "connectors", propagate = false)
@Service
public final class InvokerItems {

	private final InvokerService invokers;

	InvokerItems(InvokerService invokers) {
		this.invokers = invokers;
	}

	/**
	 * Empty for an unknown invoker key and for a user without an access level. An answer must not show the difference,
	 * because it would show that the invoker exists.
	 */
	public Optional<List<InvokerItem>> itemsForView(String userId, String invokerKey) {
		return invokers.readConfigForView(userId, invokerKey)
			.map(config -> config.stream().map(InvokerItems::of).toList());
	}

	/** A key without an invoker on which the user has {@code view} gives no name. */
	public Map<String, String> namesForView(UserPrincipal reader, Collection<String> invokerKeys) {
		return invokers.namesForView(reader, invokerKeys);
	}

	/**
	 * Empty as {@link #itemsForView}. From 1 read, so that the items and the URLs are of the same version of the
	 * invoker.
	 */
	public Optional<InvokerParts> partsForView(UserPrincipal reader, String invokerKey) {
		return invokers.readForView(reader, invokerKey).map(found -> partsOf(found.invoker()));
	}

	/**
	 * Only for the address after a new value of a global variable. Its sender can have no access level on the invoker
	 * or on the connector, so no response, log line or error may show a request URL. Empty for an unknown invoker key.
	 */
	public InvokerParts partsWithoutAccessLevel(String invokerKey) {
		Optional<Invoker> invoker = invokers.readForRunWithoutAccessLevel(invokerKey);
		return new InvokerParts(withoutDefaults(invoker.map(Invoker::config).orElse(List.of())),
				invoker.map(InvokerItems::requestUrlsOf).orElse(List.of()));
	}

	/** Examines no access level: the reader of a connector can have none on its invoker. */
	public List<InvokerItem> itemsForConnectorRead(String invokerKey) {
		return withoutDefaults(invokers.readConfigWithoutAccessLevel(invokerKey));
	}

	/**
	 * Gives 1 invoker at a time, because the items of all invokers together can be too large for the memory. So the
	 * action must keep only what it needs of them.
	 */
	public void forEachWithoutAccessLevel(Collection<String> invokerKeys,
			BiConsumer<String, List<InvokerItem>> action) {
		invokers.forEachConfigWithoutAccessLevel(invokerKeys,
				(invokerKey, config) -> action.accept(invokerKey, withoutDefaults(config)));
	}

	public Optional<InvokerTestParts> testPartsWithoutAccessLevel(String invokerKey) {
		return invokers.readTestSourceWithoutAccessLevel(invokerKey).map(InvokerItems::testPartsOf);
	}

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
				invoker.map(Invoker::authentication).orElse(List.of()),
				invoker.map(Invoker::tooManyRequests).orElse(List.of()), named);
	}

	public Map<String, Long> revisionsWithoutAccessLevel(Collection<String> invokerKeys) {
		return invokers.readRevisionsWithoutAccessLevel(invokerKeys);
	}

	private static InvokerTestParts testPartsOf(InvokerTestSource source) {
		return new InvokerTestParts(withoutDefaults(source.config()),
				source.config().stream().map(InvokerItems::forRequest).toList(), source.authentication(),
				source.test(), source.revision());
	}

	private static ConfigItem forRequest(ConfigItem item) {
		if (ItemAccess.of(item.access()) == ItemAccess.PRIVATE) {
			return new ConfigItem(item.name(), item.access(), null, item.encode(), item.lifetime(), item.value());
		}
		return new ConfigItem(item.name(), item.access(), null, null, null, null);
	}

	private static InvokerParts partsOf(Invoker invoker) {
		List<ConfigItem> config = invoker.config() == null ? List.of() : invoker.config();
		return new InvokerParts(config.stream().map(InvokerItems::of).toList(), requestUrlsOf(invoker));
	}

	private static List<String> requestUrlsOf(Invoker invoker) {
		return Stream.concat(urlsOf(invoker.authentication()), urlsOf(invoker.operations())).toList();
	}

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

	private static InvokerItem withoutDefault(ConfigItem item) {
		ItemAccess access = ItemAccess.of(item.access());
		boolean required = access != ItemAccess.PRIVATE && Boolean.TRUE.equals(item.required());
		return new InvokerItem(item.name(), access, required, null);
	}

}
