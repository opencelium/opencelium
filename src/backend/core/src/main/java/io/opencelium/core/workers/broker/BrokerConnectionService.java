package io.opencelium.core.workers.broker;

import java.util.Objects;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.CorePublicKeyMessage;
import io.opencelium.common.transport.KeyId;
import io.opencelium.core.secrets.keys.CorePublicKey;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.execution.transport.amqp.AmqpConnection;
import io.opencelium.execution.transport.amqp.AmqpConnectionState;
import io.opencelium.execution.transport.amqp.AmqpConnectionValues;

/// The connection of this core instance to the RabbitMQ of the `broker` settings.
public final class BrokerConnectionService {

	private static final Log log = LogFactory.getLog(BrokerConnectionService.class);

	private static final String WITHOUT_TLS = "without-tls";

	private final SettingReader settings;

	private final SecretProvider secrets;

	private final CorePublicKey corePublicKey;

	private final HeartbeatListener heartbeats;

	private volatile @Nullable AmqpConnection connection;

	private @Nullable Target target;

	private volatile boolean failingToSendTheKey;

	BrokerConnectionService(SettingReader settings, SecretProvider secrets, CorePublicKey corePublicKey,
			HeartbeatListener heartbeats) {
		this.settings = settings;
		this.secrets = secrets;
		this.corePublicKey = corePublicKey;
		this.heartbeats = heartbeats;
	}

	/// Does not wait for a try to connect.
	public BrokerStatus status() {
		AmqpConnection current = connection;
		return current == null ? new BrokerStatus(AmqpConnectionState.NOT_SET.code(), null)
				: new BrokerStatus(current.state().code(), current.usesTls() ? null : WITHOUT_TLS);
	}

	public boolean isConnected() {
		return state() == AmqpConnectionState.CONNECTED;
	}

	/// The ID that a worker names in its heartbeat when it keeps the public key of this core.
	public String coreId() {
		return KeyId.of(corePublicKey.encoded());
	}

	/// Sends nothing without a connection. A failure is only a line in the log: the add of the worker is already in the
	/// database, and core sends its key again as the answer to the next heartbeat of the worker.
	public void sendCoreKey(String workerId) {
		AmqpConnection current = connection;
		if (current == null) {
			return;
		}
		try {
			current.sendCoreKey(workerId, CorePublicKeyMessage.write(corePublicKey.encoded()));
			failingToSendTheKey = false;
		}
		catch (RuntimeException failure) {
			if (!failingToSendTheKey) {
				failingToSendTheKey = true;
				// Only the class: the text of the exception can hold a value of the login.
				log.warn("Core could not send its public key to a worker because of an exception of the class "
						+ failure.getClass().getName() + ". It sends the key again after a heartbeat of the worker.");
			}
		}
	}

	AmqpConnectionState state() {
		AmqpConnection current = connection;
		return current == null ? AmqpConnectionState.NOT_SET : current.state();
	}

	/// Takes a change of the settings, and tries to connect while there is no open connection.
	synchronized void check() {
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
		connection = new AmqpConnection(next.values(), () -> passwordOf(next.password()),
				coreId(), heartbeats::read);
	}

	private byte[] passwordOf(@Nullable SecretReference reference) {
		return reference == null ? new byte[0] : secrets.read(reference);
	}

	private record Target(AmqpConnectionValues values, @Nullable SecretReference password) {

	}

}
