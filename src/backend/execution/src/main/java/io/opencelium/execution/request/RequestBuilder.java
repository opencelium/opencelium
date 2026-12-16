package io.opencelium.execution.request;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Request;

/**
 * Builds the request of 1 operation of an invoker from the values of a connector. It compares the address of the
 * request with the accepted addresses of the connector first, from the public values alone, and reads the protected
 * values only for an accepted address.
 */
public final class RequestBuilder {

	/**
	 * @param request           the request of the operation, with its placeholders and escapes
	 * @param config            the items of the config of the invoker; the access of each item decides if its value can
	 *                          take part in the address
	 * @param publicValues      the text of each public item of the connector, by item name
	 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
	 * @param protectedValues   gives the text of each protected item of the connector, by item name; called only when
	 *                          the address of the request is an accepted address
	 * @return the prepared request, no address, or the new address
	 */
	public RequestPreparation prepare(Request request, List<ConfigItem> config, Map<String, String> publicValues,
			Set<String> acceptedAddresses, Supplier<Map<String, String>> protectedValues) {
		throw new UnsupportedOperationException();
	}

}
