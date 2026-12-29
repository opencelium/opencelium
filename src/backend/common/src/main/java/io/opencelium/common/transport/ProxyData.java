package io.opencelium.common.transport;

import java.util.List;
import java.util.Objects;

/** {@code password} is a ciphertext with the key of the run, for its {@link CiphertextPlace}, never the plaintext. */
public record ProxyData(String url, String username, String password, List<String> noProxyHosts) {

	public ProxyData {
		Objects.requireNonNull(url, "url");
		noProxyHosts = List.copyOf(noProxyHosts);
	}

	/** Without the URL and the credentials: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ProxyData[authenticated=" + (username != null) + ", noProxyHosts=" + noProxyHosts.size() + "]";
	}

}
