package io.opencelium.core.connector.shared;

import io.opencelium.core.proxy.ProxyMode;

/**
 * The stored proxy of a connector as the read and the rules of the field {@code proxy} see it: the mode, and for the
 * mode {@code own} the proxy URL and the proxy username. It holds no proxy password and no secret ID, only whether
 * the secret storage keeps a proxy password.
 * <p>
 * The text of the value shows only the mode and whether a proxy password is kept, because a log line can show the text
 * of a record, and the proxy URL is an address of the network of the owner.
 *
 * @param mode         the mode of the connector proxy
 * @param url          the proxy URL for the mode {@code own}; {@code null} for the other modes
 * @param username     the proxy username; {@code null} when the proxy has none
 * @param passwordKept {@code true} when the secret storage keeps a proxy password for the connector
 */
public record ConnectorProxy(ProxyMode mode, String url, String username, boolean passwordKept) {

	/** The proxy of a connector that has none of its own: it uses the global proxy of the tenant. */
	public static final ConnectorProxy INHERIT = new ConnectorProxy(ProxyMode.INHERIT, null, null, false);

	/** Without the proxy URL and the proxy username. */
	@Override
	public String toString() {
		return "ConnectorProxy[mode=" + mode + ", passwordKept=" + passwordKept + "]";
	}

}
