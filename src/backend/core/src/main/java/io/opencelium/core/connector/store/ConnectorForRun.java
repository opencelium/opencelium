package io.opencelium.core.connector.store;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.values.StoredValues;

public record ConnectorForRun(String key, String owner, int timeoutSeconds, boolean tlsCertificateCheck,
		StoredValues values, List<String> addresses, ConnectorProxy proxy, Map<String, SecretReference> secrets,
		SecretReference proxyPassword, @Nullable ConnectorLimits limits) {

	public ConnectorForRun {
		// Not Map.copyOf: it is very slow with many names of 1 hash code, which an OpenCelium user can choose.
		secrets = Collections.unmodifiableMap(new HashMap<>(secrets));
	}

	public ConnectorForRun(String key, String owner, int timeoutSeconds, boolean tlsCertificateCheck,
			StoredValues values, List<String> addresses, ConnectorProxy proxy, Map<String, SecretReference> secrets,
			SecretReference proxyPassword) {
		this(key, owner, timeoutSeconds, tlsCertificateCheck, values, addresses, proxy, secrets, proxyPassword, null);
	}

	/** Without the values, the addresses and the proxy: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorForRun[key=" + key + "]";
	}

}
