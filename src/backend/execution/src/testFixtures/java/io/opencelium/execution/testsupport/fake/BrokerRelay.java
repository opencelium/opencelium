package io.opencelium.execution.testsupport.fake;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ServerSocketFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/// Stands between OpenCelium and the RabbitMQ server of the tests, on a free port of 127.0.0.1. It gives each byte to the
/// other side without a change. After [#cut()] it ends each connection, as a broker that is down, until [#restore()].
public final class BrokerRelay implements AutoCloseable {

	private static final byte[] LOOPBACK = { 127, 0, 0, 1 };

	private final String brokerHost;

	private final int brokerPort;

	private final ServerSocket server;

	/// The sockets of OpenCelium, without those of the relay to the broker.
	private final Set<Socket> clients = ConcurrentHashMap.newKeySet();

	private final AtomicInteger accepted = new AtomicInteger();

	private volatile boolean cut;

	public BrokerRelay(String brokerHost, int brokerPort) {
		this(brokerHost, brokerPort, ServerSocketFactory.getDefault());
	}

	/// The relay speaks TLS with OpenCelium, and it shows the certificate of the context. It speaks no TLS with RabbitMQ.
	public BrokerRelay(String brokerHost, int brokerPort, SSLContext tls) {
		this(brokerHost, brokerPort, tls.getServerSocketFactory());
	}

	private BrokerRelay(String brokerHost, int brokerPort, ServerSocketFactory sockets) {
		this.brokerHost = brokerHost;
		this.brokerPort = brokerPort;
		try {
			server = sockets.createServerSocket(0, 50, InetAddress.getByAddress(LOOPBACK));
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The relay to RabbitMQ did not start.", ex);
		}
		Thread.ofVirtual().start(this::acceptEach);
	}

	public String host() {
		return server.getInetAddress().getHostAddress();
	}

	public int port() {
		return server.getLocalPort();
	}

	public int openConnections() {
		return clients.size();
	}

	/// The connections of OpenCelium from the start of the relay, also those that ended.
	public int allConnections() {
		return accepted.get();
	}

	public void cut() {
		cut = true;
		clients.forEach(BrokerRelay::close);
	}

	public void restore() {
		cut = false;
	}

	@Override
	public void close() {
		cut();
		try {
			server.close();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The relay to RabbitMQ did not close.", ex);
		}
	}

	private void acceptEach() {
		while (true) {
			Socket client;
			try {
				client = server.accept();
				accepted.incrementAndGet();
			}
			catch (IOException closed) {
				return;
			}
			Thread.ofVirtual().start(() -> connect(client));
		}
	}

	private void connect(Socket client) {
		clients.add(client);
		// After the add: else a cut at the same time misses this connection.
		if (cut) {
			end(client);
			return;
		}
		try (Socket broker = brokerFor(client)) {
			Thread.ofVirtual().start(() -> copy(client, broker));
			copy(broker, client);
		}
		catch (IOException noBroker) {
			// The client sees the end of its connection.
		}
		finally {
			end(client);
		}
	}

	/// The TLS handshake comes first, so a refused certificate makes no connection to RabbitMQ.
	private Socket brokerFor(Socket client) throws IOException {
		if (client instanceof SSLSocket secured) {
			secured.startHandshake();
		}
		return new Socket(brokerHost, brokerPort);
	}

	/// Ends the 2 connections when 1 side ends, so the copy of the other direction ends too.
	private static void copy(Socket from, Socket to) {
		try (from; to) {
			from.getInputStream().transferTo(to.getOutputStream());
		}
		catch (IOException closed) {
			// The other side, or a cut of the test, closed the connection.
		}
	}

	private void end(Socket client) {
		close(client);
		clients.remove(client);
	}

	private static void close(Socket socket) {
		try {
			socket.close();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("A connection of the relay to RabbitMQ did not close.", ex);
		}
	}

}
