package io.opencelium.common.transport;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

/**
 * In {@code config}, an item is protected when core keeps its value as a secret, also when the invoker has it as a
 * public item now.
 */
public record ConnectorData(List<ConfigItem> config, List<Operation> authentication, Map<String, String> publicValues,
		Set<String> acceptedAddresses, int timeoutSeconds, boolean tlsCertificateCheck, ProxyData proxy,
		@Nullable ConnectorLimits limits, Map<String, String> secrets) {

	public ConnectorData {
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
		// Not Map.copyOf and Set.copyOf: an OpenCelium user can choose many names and addresses with 1 hash code, and
		// only a HashMap and a HashSet stay fast then.
		publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
		acceptedAddresses = Collections.unmodifiableSet(new HashSet<>(acceptedAddresses));
		secrets = Collections.unmodifiableMap(new HashMap<>(secrets));
	}

	public ConnectorData(List<ConfigItem> config, List<Operation> authentication, Map<String, String> publicValues,
			Set<String> acceptedAddresses, int timeoutSeconds, boolean tlsCertificateCheck, ProxyData proxy,
			Map<String, String> secrets) {
		this(config, authentication, publicValues, acceptedAddresses, timeoutSeconds, tlsCertificateCheck, proxy, null,
				secrets);
	}

	/** Without the values and the ciphertexts: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ConnectorData[config=" + config.size() + ", authentication=" + authentication.size() + ", publicValues="
				+ publicValues.size() + ", acceptedAddresses=" + acceptedAddresses.size() + ", proxy=" + proxy
				+ ", secrets=" + secrets.size() + "]";
	}

}
