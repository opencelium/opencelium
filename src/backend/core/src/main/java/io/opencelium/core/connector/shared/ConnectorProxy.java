package io.opencelium.core.connector.shared;

import io.opencelium.core.proxy.ProxyMode;

public record ConnectorProxy(ProxyMode mode, String url, String username, boolean passwordKept) {

	public static final ConnectorProxy INHERIT = new ConnectorProxy(ProxyMode.INHERIT, null, null, false);

	/** Without the proxy URL and the proxy username: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorProxy[mode=" + mode + ", passwordKept=" + passwordKept + "]";
	}

}
