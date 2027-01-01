package io.opencelium.core.workers.broker;

import java.util.Objects;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.execution.transport.amqp.AmqpConnection;
import io.opencelium.execution.transport.amqp.AmqpConnectionState;
import io.opencelium.execution.transport.amqp.AmqpConnectionValues;

/// The connection of this core instance to the RabbitMQ of the `broker` settings.
public final class BrokerConnectionService {

	private static final Log log = LogFactory.getLog(BrokerConnectionService.class);

	private static final String NOT_SET = "not-set";

	private static final String WITHOUT_TLS = "without-tls";

	private final SettingReader settings;

	private final SecretProvider secrets;

	private volatile @Nullable AmqpConnection connection;

	private @Nullable Target target;

	private String loggedState = NOT_SET;

	BrokerConnectionService(SettingReader settings, SecretProvider secrets) {
		this.settings = settings;
		this.secrets = secrets;
	}

	/// Does not wait for a try to connect.
	public BrokerStatus status() {
		AmqpConnection current = connection;
		return current == null ? new BrokerStatus(NOT_SET, null)
				: new BrokerStatus(current.state().code(), current.usesTls() ? null : WITHOUT_TLS);
	}

	/// Takes a change of the settings, and tries to connect while there is no open connection.
	synchronized void check() {
		// First, else a connection that was lost and that comes back in this check leaves no line in the log.
		logTheStateWhenItChanged();
		// Each read of a setting is 1 read of the database. A new address comes with a new password, so the values belong
		// to this password only when its reference is the same after them. Else core could send it to another address.
		Optional<SecretReference> password = settings.secretReference(BrokerSettings.PASSWORD.key());
		Target read = settings.host(BrokerSettings.HOST.key())
				.map(host -> new Target(new AmqpConnectionValues(host,
						settings.optionalInteger(BrokerSettings.PORT.key()).orElse(null),
						settings.text(BrokerSettings.VIRTUAL_HOST.key()).orElseThrow(),
						settings.text(BrokerSettings.USERNAME.key()).orElse(null),
						settings.truthValue(BrokerSettings.TLS.key()),
						settings.text(BrokerSettings.CA_CERTIFICATE.key()).orElse(null)), password.orElse(null)))
				.orElse(null);
		if (!password.equals(settings.secretReference(BrokerSettings.PASSWORD.key()))) {
			return;
		}
		if (!Objects.equals(read, target)) {
			use(read);
		}
		AmqpConnection current = connection;
		if (current != null) {
			current.connect();
		}
		logTheStateWhenItChanged();
	}

	synchronized void close() {
		use(null);
	}

	private void use(@Nullable Target next) {
		AmqpConnection current = connection;
		if (current != null) {
			current.close();
		}
		target = next;
		if (next == null) {
			connection = null;
			return;
		}
		// The password of this reference, not of a later read: a later password can belong to another address.
		connection = new AmqpConnection(next.values(), () -> passwordOf(next.password()));
		if (!next.values().tls()) {
			log.warn("The broker connection has no TLS: the broker password goes to RabbitMQ as plaintext.");
		}
	}

	private byte[] passwordOf(@Nullable SecretReference reference) {
		return reference == null ? new byte[0] : secrets.read(reference);
	}

	private void logTheStateWhenItChanged() {
		String state = status().state();
		if (state.equals(loggedState)) {
			return;
		}
		loggedState = state;
		String message = "The state of the broker connection is " + state + ".";
		if (state.equals(NOT_SET) || state.equals(AmqpConnectionState.CONNECTED.code())) {
			log.info(message);
		}
		else {
			log.warn(message);
		}
	}

	private record Target(AmqpConnectionValues values, @Nullable SecretReference password) {

	}

}
