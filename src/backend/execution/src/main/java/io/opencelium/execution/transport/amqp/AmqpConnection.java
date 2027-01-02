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
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.DnsRecordIpAddressResolver;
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
			connection = open();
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

	private ConnectionFactory factory() {
		ConnectionFactory factory = new ConnectionFactory();
		factory.setVirtualHost(values.virtualHost());
		// Our own login also when it is empty: without a value the library logs in as guest.
		factory.setCredentialsProvider(new Login());
		// The caller starts each try, so the library must start none of its own.
		factory.setAutomaticRecoveryEnabled(false);
		factory.setConnectionTimeout((int) LONGEST_CONNECT.toMillis());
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

	/// The broker refuses a virtual host or a permission when it closes the connection with 1 of these codes.
	private static AmqpConnectionState causeOf(Exception failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof CertificateException) {
				return CERTIFICATE_REFUSED;
			}
		}
		boolean refused = failure instanceof AuthenticationFailureException
				|| failure.getCause() instanceof ShutdownSignalException shutdown
						&& shutdown.getReason() instanceof AMQP.Connection.Close close
						&& (close.getReplyCode() == AMQP.ACCESS_REFUSED || close.getReplyCode() == AMQP.NOT_ALLOWED);
		return refused ? LOGIN_REFUSED : NOT_REACHABLE;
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
