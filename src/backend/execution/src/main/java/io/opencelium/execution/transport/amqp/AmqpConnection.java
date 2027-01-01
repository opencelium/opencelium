package io.opencelium.execution.transport.amqp;

import java.util.function.Supplier;

public final class AmqpConnection implements AutoCloseable {

	private final AmqpConnectionValues values;

	private final Supplier<byte[]> password;

	/// The password must be a new array at each call, because the connection zeroes it after use. It is empty without a
	/// password.
	public AmqpConnection(AmqpConnectionValues values, Supplier<byte[]> password) {
		this.values = values;
		this.password = password;
	}

	/// Tries 1 time, and does nothing while the connection is open. A failure is a state and not an exception.
	public void connect() {
		throw new UnsupportedOperationException();
	}

	public AmqpConnectionState state() {
		throw new UnsupportedOperationException();
	}

	@Override
	public void close() {
		throw new UnsupportedOperationException();
	}

}
