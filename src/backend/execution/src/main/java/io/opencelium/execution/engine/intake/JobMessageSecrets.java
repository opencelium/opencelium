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
 * Gives the secrets in the job message of 1 run to the nodes that send them: the protected items of the connectors, the
 * proxy passwords and the secret global variables. It decrypts a secret again for each request and keeps no plaintext, so
 * a secret is in the memory only while a request needs it. Each operation that decrypts gives an
 * {@link IllegalStateException} after the close of the key of the run, and for a ciphertext of another place.
 */
final class JobMessageSecrets {

	private final JobMessage message;

	private final RunSecretReader reader;

	/**
	 * @param message the data of the run
	 * @param key     the key of the run, which the caller closes at the end of the run
	 */
	JobMessageSecrets(JobMessage message, RunKey key) {
		this.message = message;
		this.reader = new RunSecretReader(message.run(), key);
	}

	/** @return for each secret global variable of the run, by its name, the operation that decrypts its value */
	Map<String, Supplier<String>> globalVariables() {
		Map<String, Supplier<String>> plaintexts = new HashMap<>();
		message.globalVariables().forEach((name, variable) -> {
			if (variable.secret() != null) {
				plaintexts.put(name, () -> reader.textOf(CiphertextPlace.ofGlobalVariable(name), variable.secret()));
			}
		});
		return plaintexts;
	}

	/** @return the global proxy of the tenant for each {@code request} node, which has no connector and no item */
	NodeSecrets ofRequestNodes() {
		return new Decrypted(Map::of, message.globalProxy(), CiphertextPlace.ofGlobalProxyPassword());
	}

	/**
	 * @param connector the connector key of an {@code operation} node of the run
	 * @return the protected values of the connector, and its effective proxy
	 */
	NodeSecrets ofConnector(String connector) {
		ConnectorData data = message.connectors().get(connector);
		return new Decrypted(() -> protectedValuesOf(connector, data.secrets()), data.proxy(),
				CiphertextPlace.ofProxyPassword(connector));
	}

	/** @param ciphertexts the ciphertext of each protected item that has a value, by item name */
	private Map<String, String> protectedValuesOf(String connector, Map<String, String> ciphertexts) {
		Map<String, String> values = new HashMap<>();
		ciphertexts.forEach((item, ciphertext) -> values.put(item,
				reader.textOf(CiphertextPlace.ofItem(connector, item), ciphertext)));
		return values;
	}

	/** The secrets of 1 kind of node. The object holds only ciphertexts. */
	private final class Decrypted implements NodeSecrets {

		private final Supplier<Map<String, String>> protectedValues;

		private final ProxyData proxy;

		private final CiphertextPlace placeOfThePassword;

		/** @param proxy the proxy of each request; {@code null} for none */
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
			// The address comes first, so that an incorrect proxy leaves no password in the memory.
			ProxyAddress address = ProxyAddress.parse(proxy.url())
				.orElseThrow(() -> new IllegalStateException("A proxy of the run has no correct proxy URL."));
			// A proxy without a username has no password, and core puts none into the job message.
			byte[] password = proxy.password() == null ? null
					: reader.bytesOf(placeOfThePassword, proxy.password());
			return Optional.of(new RequestProxy(address, proxy.username(), password, proxy.noProxyHosts()));
		}

	}

}
