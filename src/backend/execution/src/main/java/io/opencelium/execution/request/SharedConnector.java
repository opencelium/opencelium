package io.opencelium.execution.request;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

/**
 * The part of a connector that all its requests share: the items and the authentication steps of the invoker, the public
 * values and the accepted addresses. It holds no value of a protected item. A private item has its text, which can hold a
 * credential, so the text form of the object shows only numbers.
 * <p>
 * An invoker can have very many items and steps, and very many requests can need 1 connector. So the caller makes this
 * object 1 time for the connector, and each request then finds an item or a step by its name, without a look at the other
 * ones. The class is no record, because it calculates these look-ups from the lists of the invoker. Many threads can use 1
 * object at the same time.
 */
public final class SharedConnector {

	private static final String PUBLIC = "public";

	private final List<ConfigItem> config;

	private final List<Operation> authentication;

	/** The first item with each name. */
	private final Map<String, ConfigItem> items = new HashMap<>();

	/** Each name that an item with the access {@code public} has. */
	private final Set<String> publicNames = new HashSet<>();

	/** The first authentication step with each ID. */
	private final Map<String, Operation> steps = new HashMap<>();

	/** The place of each of these steps in the list of the invoker. */
	private final Map<String, Integer> placesOfTheSteps = new HashMap<>();

	private final Map<String, String> publicValues;

	private final Set<String> acceptedAddresses;

	/** The address of each step that has one, by step ID; {@code null} before the first question. Guarded by this object. */
	private Map<String, RequestAddress> addressesOfTheSteps;

	/**
	 * Copies the lists, the values and the addresses, so that a later change of the caller does not change the object.
	 *
	 * @param config            the items of the config of the invoker, with the access of each item, and the text, the encode
	 *                          and the lifetime of each private item
	 * @param authentication    the authentication steps of the invoker, in the order of the invoker
	 * @param publicValues      the text of each public item that has a value, by item name
	 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
	 */
	public SharedConnector(List<ConfigItem> config, List<Operation> authentication, Map<String, String> publicValues,
			Set<String> acceptedAddresses) {
		this.config = List.copyOf(config);
		this.authentication = List.copyOf(authentication);
		// Not Map.copyOf and Set.copyOf: an OpenCelium user can choose many names and addresses with 1 hash code, and only a
		// HashMap and a HashSet stay fast then.
		this.publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
		this.acceptedAddresses = Collections.unmodifiableSet(new HashSet<>(acceptedAddresses));
		for (ConfigItem item : this.config) {
			items.putIfAbsent(item.name(), item);
			if (PUBLIC.equals(item.access())) {
				publicNames.add(item.name());
			}
		}
		for (int i = 0; i < this.authentication.size(); i++) {
			Operation step = this.authentication.get(i);
			if (steps.putIfAbsent(step.id(), step) == null) {
				placesOfTheSteps.put(step.id(), i);
			}
		}
	}

	/** @return the items of the config of the invoker */
	public List<ConfigItem> config() {
		return config;
	}

	/** @return the authentication steps of the invoker, in the order of the invoker */
	public List<Operation> authentication() {
		return authentication;
	}

	/** @return the text of each public item that has a value, by item name */
	public Map<String, String> publicValues() {
		return publicValues;
	}

	/** @return the accepted addresses of the connector */
	public Set<String> acceptedAddresses() {
		return acceptedAddresses;
	}

	/** @return the name of each item, in a set that does not change */
	public Set<String> itemNames() {
		return Collections.unmodifiableSet(items.keySet());
	}

	/** @return the item with this name, the first one of 2 items with 1 name; {@code null} for none */
	public ConfigItem item(String name) {
		return items.get(name);
	}

	/** @return {@code true} when an item with this name has the access {@code public} */
	boolean isPublic(String name) {
		return publicNames.contains(name);
	}

	/** @return the authentication step with this ID, the first one of 2 steps with 1 ID; {@code null} for none */
	public Operation step(String id) {
		return steps.get(id);
	}

	/**
	 * @param ids the IDs of steps of this connector
	 * @return the same IDs in the order of the invoker
	 */
	public List<String> inTheOrderOfTheInvoker(Collection<String> ids) {
		return ids.stream().sorted(Comparator.comparing(placesOfTheSteps::get)).toList();
	}

	/**
	 * Gives the address of the URL of an authentication step, as {@link RequestAddress#of(String, SharedConnector)}
	 * describes it, but with 1 count of the texts of the public items for all steps together. The count goes through the
	 * steps in the order of the invoker. The step whose texts take the count above the limit of
	 * {@value RequestLimits#MAX_CHARACTERS} characters has no address, and each step after it has none either. So the answer
	 * for a step is the same for each request, also when the request does not need the steps before it.
	 * <p>
	 * Each step can name a large value many times, so with 1 count for each step, many steps could take very much time. The
	 * first question calculates the addresses of all steps, and a question at the same time waits for this 1 calculation.
	 *
	 * @param id the ID of a step of this connector
	 * @return the address of the step; empty when it has none
	 */
	public Optional<RequestAddress> addressOfStep(String id) {
		return Optional.ofNullable(addressesOfTheSteps().get(id));
	}

	private synchronized Map<String, RequestAddress> addressesOfTheSteps() {
		if (addressesOfTheSteps == null) {
			Map<String, RequestAddress> addresses = new HashMap<>();
			RequestAddress.Replacement countedForAll = new RequestAddress.Replacement(this);
			for (Operation step : authentication) {
				if (countedForAll.isAboveTheLimit()) {
					break;
				}
				// Another step with the ID of an earlier one is never a part of a run.
				if (steps.get(step.id()) == step) {
					RequestAddress.addressOf(step.request().url(), countedForAll)
						.ifPresent(address -> addresses.put(step.id(), address));
				}
			}
			addressesOfTheSteps = addresses;
		}
		return addressesOfTheSteps;
	}

	@Override
	public String toString() {
		return "SharedConnector[config=" + config.size() + ", authentication=" + authentication.size() + ", publicValues="
				+ publicValues.size() + ", acceptedAddresses=" + acceptedAddresses.size() + "]";
	}

}
