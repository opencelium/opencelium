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
import io.opencelium.common.invoker.RefusalRule;

/**
 * Make it 1 time for a connector and not for each request: an invoker can have very many items and steps, and a request
 * must not go through all of them.
 */
public final class SharedConnector {

	private static final String PUBLIC = "public";

	private final List<ConfigItem> config;

	private final List<Operation> authentication;

	private final Map<String, ConfigItem> items = new HashMap<>();

	private final Set<String> publicNames = new HashSet<>();

	private final Map<String, Operation> steps = new HashMap<>();

	private final Map<String, Integer> placesOfTheSteps = new HashMap<>();

	private final Map<String, String> publicValues;

	private final Set<String> acceptedAddresses;

	private final List<RefusalRule> refusalRules;

	private Map<String, RequestAddress> addressesOfTheSteps;

	public SharedConnector(List<ConfigItem> config, List<Operation> authentication, Map<String, String> publicValues,
			Set<String> acceptedAddresses) {
		this(config, authentication, publicValues, acceptedAddresses, List.of());
	}

	public SharedConnector(List<ConfigItem> config, List<Operation> authentication, Map<String, String> publicValues,
			Set<String> acceptedAddresses, List<RefusalRule> refusalRules) {
		this.refusalRules = List.copyOf(refusalRules);
		this.config = List.copyOf(config);
		this.authentication = List.copyOf(authentication);
		// Not Map.copyOf and Set.copyOf: a person can choose many names and addresses with 1 hash code, and only a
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

	public List<ConfigItem> config() {
		return config;
	}

	public List<Operation> authentication() {
		return authentication;
	}

	public Map<String, String> publicValues() {
		return publicValues;
	}

	public Set<String> acceptedAddresses() {
		return acceptedAddresses;
	}

	public List<RefusalRule> refusalRules() {
		return refusalRules;
	}

	public Set<String> itemNames() {
		return Collections.unmodifiableSet(items.keySet());
	}

	public ConfigItem item(String name) {
		return items.get(name);
	}

	boolean isPublic(String name) {
		return publicNames.contains(name);
	}

	public Operation step(String id) {
		return steps.get(id);
	}

	public List<String> inTheOrderOfTheInvoker(Collection<String> ids) {
		return ids.stream().sorted(Comparator.comparing(placesOfTheSteps::get)).toList();
	}

	/**
	 * 1 count of the public values for all steps, in the order of the invoker, because each step can name a large value
	 * many times. The step that goes above the limit and each later one have no address, so the answer for a step is
	 * the same for each request.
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
				// A run never sends another step with the ID of an earlier one.
				if (steps.get(step.id()) == step) {
					RequestAddress.addressOf(step.request().url(), countedForAll)
						.ifPresent(address -> addresses.put(step.id(), address));
				}
			}
			addressesOfTheSteps = addresses;
		}
		return addressesOfTheSteps;
	}

	/** Only numbers, because the text of a private item can hold a credential. */
	@Override
	public String toString() {
		return "SharedConnector[config=" + config.size() + ", authentication=" + authentication.size() + ", publicValues="
				+ publicValues.size() + ", acceptedAddresses=" + acceptedAddresses.size() + "]";
	}

}
