package io.opencelium.common.transport;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;

/**
 * The data of 1 connector for a run, as the connector and its invoker have them at the start. It holds no secret. The text
 * of the record shows no value.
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
 */
public record ConnectorData(List<ConfigItem> config, List<Operation> authentication, Map<String, String> publicValues,
		Set<String> acceptedAddresses, int timeoutSeconds, boolean tlsCertificateCheck, ProxyData proxy) {

}
