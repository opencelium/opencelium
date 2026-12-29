package io.opencelium.execution.engine.intake;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.secrets.RunKey;
import io.opencelium.execution.secrets.RunSecretReader;

/**
 * Decrypts a secret again for each use and keeps no plaintext, so that a secret is in the memory only while a request
 * needs it.
 */
final class JobMessageSecrets {

	private final JobMessage message;

	private final RunSecretReader reader;

	JobMessageSecrets(JobMessage message, RunKey key) {
		this.message = message;
		this.reader = new RunSecretReader(message.run(), key);
	}

	Map<String, Supplier<String>> globalVariables() {
		Map<String, Supplier<String>> plaintexts = new HashMap<>();
		message.globalVariables().forEach((name, variable) -> {
			if (variable.secret() != null) {
				plaintexts.put(name, () -> reader.textOf(CiphertextPlace.ofGlobalVariable(name), variable.secret()));
			}
		});
		return plaintexts;
	}

	NodeSecrets ofRequestNodes() {
		return new Decrypted(Map::of, message.globalProxy(), CiphertextPlace.ofGlobalProxyPassword());
	}

	NodeSecrets ofConnector(String connector) {
		ConnectorData data = message.connectors().get(connector);
		return new Decrypted(() -> protectedValuesOf(connector, data.secrets()), data.proxy(),
				CiphertextPlace.ofProxyPassword(connector));
	}

	private Map<String, String> protectedValuesOf(String connector, Map<String, String> ciphertexts) {
		Map<String, String> values = new HashMap<>();
		ciphertexts.forEach((item, ciphertext) -> values.put(item,
				reader.textOf(CiphertextPlace.ofItem(connector, item), ciphertext)));
		return values;
	}

	private final class Decrypted implements NodeSecrets {

		private final Supplier<Map<String, String>> protectedValues;

		private final ProxyData proxy;

		private final CiphertextPlace placeOfThePassword;

		Decrypted(Supplier<Map<String, String>> protectedValues, ProxyData proxy, CiphertextPlace placeOfThePassword) {
			this.protectedValues = protectedValues;
			this.proxy = proxy;
			this.placeOfThePassword = placeOfThePassword;
		}

		@Override
		public Map<String, String> protectedValues() {
			return protectedValues.get();
		}

		@Override
		public Optional<RequestProxy> proxy() {
			if (proxy == null) {
				return Optional.empty();
			}
			// First, so that an incorrect proxy leaves no password in the memory.
			ProxyAddress address = ProxyAddress.parse(proxy.url())
				.orElseThrow(() -> new IllegalStateException("A proxy of the run has no correct proxy URL."));
			byte[] password = proxy.password() == null ? null
					: reader.bytesOf(placeOfThePassword, proxy.password());
			return Optional.of(new RequestProxy(address, proxy.username(), password, proxy.noProxyHosts()));
		}

	}

}
