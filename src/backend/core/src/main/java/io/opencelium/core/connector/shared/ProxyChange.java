package io.opencelium.core.connector.shared;

import io.opencelium.core.proxy.ProxyMode;

public record ProxyChange(ProxyMode mode, String url, String username, String newPassword, boolean keepPassword) {

	/** Without the proxy URL, the proxy username and the new proxy password: a log line can show this text. */
	@Override
	public String toString() {
		return "ProxyChange[mode=" + mode + ", keepPassword=" + keepPassword + "]";
	}

}
