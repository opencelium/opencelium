package io.opencelium.execution.request;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.ConfigItem;

/**
 * The address of a request URL: its scheme, its host and its port. The address is what a kept credential of a connector
 * may reach, so a request goes only to an address that the connector accepts. A URL has an address only with the scheme
 * {@code http} or {@code https} and a host; without a port, the default port of the scheme applies. A text of an item
 * that the invoker does not mark as public never takes part in an address, so an address holds no secret.
 *
 * @param scheme the scheme in lower case: {@code http} or {@code https}
 * @param host   the host in lower case
 * @param port   the port of the URL, or the default port of the scheme when the URL gives none
 */
public record RequestAddress(String scheme, String host, int port) {

	/**
	 * Gives the address of the URL of a request of an invoker after the replacement of its placeholders. Each
	 * placeholder takes the text of its item that the connector holds, and an item without a text gives an empty text;
	 * the text of an item in the config, a default value or the rule of a private item, does not count. A backslash
	 * before an opening brace or a colon gives that character. The host is the host that an HTTP client connects to,
	 * so user information before a {@code @} is no part of the address.
	 *
	 * @param url    the URL of a request as the invoker gives it, with its placeholders and escapes
	 * @param config the items of the config of the invoker; only the access of each item counts
	 * @param texts  the text of each item of the connector that core keeps as a text, by item name
	 * @return the address; nothing when the scheme is not {@code http} or {@code https}, when the URL has no host, or
	 *         when an item that the invoker does not mark as public is in the scheme, the host or the port
	 */
	public static Optional<RequestAddress> of(String url, List<ConfigItem> config, Map<String, String> texts) {
		throw new UnsupportedOperationException();
	}

	/** @return the address as {@code scheme://host:port}, with the port also when it is the default port */
	public String text() {
		throw new UnsupportedOperationException();
	}

}
