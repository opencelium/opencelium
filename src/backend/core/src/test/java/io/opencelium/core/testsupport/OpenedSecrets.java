package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Map;

import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.secrets.RunSecretCipher;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Decrypts the secrets of a connector in an opened job message, as the engine does it for a request: with the key of the
 * run, for the run ID of the job message, and each ciphertext at its own place.
 */
public final class OpenedSecrets {

	private OpenedSecrets() {
	}

	/** The secret of each protected item of the connector that has a ciphertext, by item name. */
	public static Map<String, String> ofItems(OpenedJobMessage opened, String connector) {
		Map<String, String> secrets = new HashMap<>();
		dataOf(opened, connector).secrets()
			.forEach((item, ciphertext) -> secrets.put(item,
					decrypt(opened, CiphertextPlace.ofItem(connector, item), ciphertext)));
		return secrets;
	}

	/** The proxy password of the connector, which must have a proxy with a ciphertext. */
	public static String proxyPasswordOf(OpenedJobMessage opened, String connector) {
		ProxyData proxy = dataOf(opened, connector).proxy();
		assertThat(proxy).as("the proxy of the connector").isNotNull();
		assertThat(proxy.password()).as("the ciphertext of the proxy password").isNotNull();
		return decrypt(opened, CiphertextPlace.ofProxyPassword(connector), proxy.password());
	}

	private static ConnectorData dataOf(OpenedJobMessage opened, String connector) {
		assertThat(opened.message().connectors()).as("the connectors of the job message").containsKey(connector);
		return opened.message().connectors().get(connector);
	}

	private static String decrypt(OpenedJobMessage opened, CiphertextPlace place, String ciphertext) {
		try {
			return new String(
					RunSecretCipher.decrypt(opened.key().secretKey(), opened.message().run(), place, ciphertext),
					StandardCharsets.UTF_8);
		}
		catch (GeneralSecurityException refused) {
			throw new AssertionError("A ciphertext of the job message does not decrypt at its place.", refused);
		}
	}

}
