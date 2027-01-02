package io.opencelium.execution.transport.amqp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Address;
import com.rabbitmq.client.AuthenticationFailureException;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.DnsRecordIpAddressResolver;
import com.rabbitmq.client.Method;
import com.rabbitmq.client.ShutdownSignalException;
import com.rabbitmq.client.impl.CredentialsProvider;
import com.rabbitmq.client.impl.ForgivingExceptionHandler;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.execution.secrets.TlsContext;

import static io.opencelium.execution.transport.amqp.AmqpConnectionState.CERTIFICATE_REFUSED;
import static io.opencelium.execution.transport.amqp.AmqpConnectionState.CONNECTED;
import static io.opencelium.execution.transport.amqp.AmqpConnectionState.LOGIN_REFUSED;
import static io.opencelium.execution.transport.amqp.AmqpConnectionState.NOT_REACHABLE;

public final class AmqpConnection implements AutoCloseable {

	private static final Log log = LogFactory.getLog(AmqpConnection.class);

	/// The library waits 60 seconds for a host that does not answer.
	private static final Duration LONGEST_CONNECT = Duration.ofSeconds(10);

	private static final Duration LONGEST_CLOSE = Duration.ofSeconds(5);

	/// The library waits 10 minutes for the answer to a request on a channel.
	private static final Duration LONGEST_ANSWER = Duration.ofSeconds(10);

	private static final String HEARTBEAT_EXCHANGE = "opencelium.heartbeats";

	private final AmqpConnectionValues values;

	private final Supplier<byte[]> password;

	private volatile @Nullable Connection connection;

	/// The cause while there is no connection object.
	private volatile AmqpConnectionState failure = NOT_REACHABLE;

	/// The password must be a new array at each call, because the connection zeroes it after use. It is empty without a
	/// password.
	public AmqpConnection(AmqpConnectionValues values, Supplier<byte[]> password) {
		this.values = values;
		this.password = password;
		if (!values.tls()) {
			log.warn("The broker connection has no TLS: the broker password goes to RabbitMQ as plaintext.");
		}
	}

	/// Tries 1 time, and does nothing while the connection is open. A failure is a state and not an exception.
	public synchronized void connect() {
		Connection current = connection;
		if (current != null && current.isOpen()) {
			return;
		}
		try {
			Connection opened = open();
			examinePermissions(opened);
			connection = opened;
		}
		catch (IOException | TimeoutException | ShutdownSignalException ex) {
			failure = causeOf(ex);
			connection = null;
		}
	}

	/// Does not wait for a try to connect.
	public AmqpConnectionState state() {
		Connection current = connection;
		if (current == null) {
			return failure;
		}
		return current.isOpen() ? CONNECTED : NOT_REACHABLE;
	}

	public boolean usesTls() {
		return values.tls();
	}

	/// Sends nothing without a connection, whose state already gives the cause. A lost one that is not yet replaced makes
	/// the send fail. Not synchronized, so that a slow send does not hold up the next try to connect.
	public void sendHeartbeat(byte[] message) {
		Connection current = connection;
		if (current == null) {
			return;
		}
		// A new channel: 2 threads must not share one, and the broker closes a channel after an error.
		try (Channel channel = current.createChannel()) {
			// Before each heartbeat, because somebody can delete the exchange while the connection is open.
			declareHeartbeatExchange(channel);
			// A publish has no answer, so only a confirm shows that the broker did not refuse the heartbeat.
			channel.confirmSelect();
			channel.basicPublish(HEARTBEAT_EXCHANGE, "", null, message);
			channel.waitForConfirmsOrDie(LONGEST_ANSWER.toMillis());
		}
		catch (IOException | TimeoutException | ShutdownSignalException | InterruptedException ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			throw new IllegalStateException("A heartbeat did not go to RabbitMQ.", ex);
		}
	}

	@Override
	public synchronized void close() {
		Connection current = connection;
		if (current != null) {
			current.abort((int) LONGEST_CLOSE.toMillis());
			failure = NOT_REACHABLE;
			connection = null;
		}
	}

	/// 1 address for each try: for more, the library sends the password on after a refused login and gives only the last
	/// failure. Not newConnection(List): it resolves the name of a list with 1 address again. The addresses of the
	/// resolver keep the host name, which a check of the certificate needs.
	private Connection open() throws IOException, TimeoutException {
		ConnectionFactory factory = factory();
		var addresses = new DnsRecordIpAddressResolver(values.host(), values.portOrDefault()).getAddresses().iterator();
		while (true) {
			Address address = addresses.next();
			try {
				return factory.newConnection(() -> List.of(address));
			}
			catch (IOException | TimeoutException | ShutdownSignalException ex) {
				// A refusal must stay the cause: at the next address of the host, maybe nothing listens.
				if (!addresses.hasNext() || causeOf(ex) != NOT_REACHABLE) {
					throw ex;
				}
			}
		}
	}

	/// At a new connection, so that a missing permission is its state and not only a failed send.
	private void examinePermissions(Connection opened) throws IOException, TimeoutException {
		try (Channel channel = opened.createChannel()) {
			declareHeartbeatExchange(channel);
			// No such binding exists, so nothing changes. But without the write or the read permission, the broker refuses it.
			channel.exchangeUnbind(HEARTBEAT_EXCHANGE, HEARTBEAT_EXCHANGE, "");
		}
		catch (IOException | TimeoutException | ShutdownSignalException ex) {
			opened.abort((int) LONGEST_CLOSE.toMillis());
			throw ex;
		}
	}

	/// Each declaration of the exchange must have the same flags, else the broker refuses it.
	private static void declareHeartbeatExchange(Channel channel) throws IOException {
		channel.exchangeDeclare(HEARTBEAT_EXCHANGE, BuiltinExchangeType.FANOUT, true);
	}

	private ConnectionFactory factory() {
		ConnectionFactory factory = new ConnectionFactory();
		factory.setVirtualHost(values.virtualHost());
		// Our own login also when it is empty: without a value the library logs in as guest.
		factory.setCredentialsProvider(new Login());
		// The caller starts each try, so the library must start none of its own.
		factory.setAutomaticRecoveryEnabled(false);
		factory.setConnectionTimeout((int) LONGEST_CONNECT.toMillis());
		factory.setChannelRpcTimeout((int) LONGEST_ANSWER.toMillis());
		if (values.tls()) {
			factory.useSslProtocol(TlsContext.of(values.caCertificates()));
			// Without this check, each certificate of the CA passes for each host, so it must not hang on a default.
			factory.enableHostnameVerification();
		}
		factory.setExceptionHandler(new ForgivingExceptionHandler() {

			@Override
			public void handleUnexpectedConnectionDriverException(Connection failed, Throwable exception) {
				// Else the library logs "Socket closed" at each refused try; the state already gives that cause.
				if (failed == connection) {
					super.handleUnexpectedConnectionDriverException(failed, exception);
				}
			}

		});
		return factory;
	}

	private static AmqpConnectionState causeOf(Exception failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof CertificateException) {
				return CERTIFICATE_REFUSED;
			}
		}
		boolean refused = failure instanceof AuthenticationFailureException
				|| failure.getCause() instanceof ShutdownSignalException shutdown && isRefusal(shutdown.getReason());
		return refused ? LOGIN_REFUSED : NOT_REACHABLE;
	}

	/// The broker refuses a virtual host or a permission when it closes the connection or the channel with 1 of these codes.
	private static boolean isRefusal(@Nullable Method reason) {
		int code = switch (reason) {
			case AMQP.Connection.Close close -> close.getReplyCode();
			case AMQP.Channel.Close close -> close.getReplyCode();
			case null, default -> 0;
		};
		return code == AMQP.ACCESS_REFUSED || code == AMQP.NOT_ALLOWED;
	}

	/// A provider, because the library would keep a password that it gets as a text as long as the connection lives.
	private final class Login implements CredentialsProvider {

		@Override
		public String getUsername() {
			return values.username() == null ? "" : values.username();
		}

		@Override
		public String getPassword() {
			byte[] plaintext = password.get();
			try {
				return new String(plaintext, StandardCharsets.UTF_8);
			}
			finally {
				Arrays.fill(plaintext, (byte) 0);
			}
		}

	}

}
