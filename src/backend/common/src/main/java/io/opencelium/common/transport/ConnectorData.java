package io.opencelium.common.transport;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

/**
 * The data of 1 connector for a run, as the connector and its invoker have them at the start. It holds each secret only as
 * a ciphertext with the key of the run. The text of the record shows no value and no ciphertext.
 *
 * @param config              the name and the access of each item of the invoker, and the encode, the lifetime and the text
 *                            of each private item. An item whose value core keeps as a secret is protected, also when the
 *                            invoker has it as a public item now.
 * @param authentication      the authentication steps of the invoker, in the order of the invoker
 * @param publicValues        the text of each public item that has a value, by item name
 * @param acceptedAddresses   the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param timeoutSeconds      the time limit of each request
 * @param tlsCertificateCheck {@code false} when a request does not check the TLS certificate of the external system
 * @param proxy               the effective proxy of the connector; {@code null} for none
 * @param secrets             the ciphertext of each protected item that has a value, by item name; each one is for the
 *                            place {@link CiphertextPlace#ofItem}
 */
public record ConnectorData(List<ConfigItem> config, List<Operation> authentication, Map<String, String> publicValues,
		Set<String> acceptedAddresses, int timeoutSeconds, boolean tlsCertificateCheck, ProxyData proxy,
		Map<String, String> secrets) {

	/** Copies the lists, the maps and the addresses, so that the object does not change after its constructor. */
	public ConnectorData {
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
		// Not Map.copyOf and Set.copyOf: an OpenCelium user can choose many names and addresses with 1 hash code, and only a
		// HashMap and a HashSet stay fast then.
		publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
		acceptedAddresses = Collections.unmodifiableSet(new HashSet<>(acceptedAddresses));
		secrets = Collections.unmodifiableMap(new HashMap<>(secrets));
	}

	/** Only the numbers of the parts: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ConnectorData[config=" + config.size() + ", authentication=" + authentication.size() + ", publicValues="
				+ publicValues.size() + ", acceptedAddresses=" + acceptedAddresses.size() + ", proxy=" + proxy
				+ ", secrets=" + secrets.size() + "]";
	}

}
