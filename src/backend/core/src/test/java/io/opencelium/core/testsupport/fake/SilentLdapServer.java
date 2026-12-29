package io.opencelium.core.testsupport.fake;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.awaitility.Awaitility.await;

/**
 * An LDAP server that never answers, for the tests of a wait: a TCP server on a free port of 127.0.0.1 that accepts
 * each connection and then neither reads nor writes. A request with {@code ldap} gets no answer, and a connection with
 * {@code ldaps} gets no answer to its TLS ClientHello, so the TLS handshake never ends. The accepted connections stay
 * open until {@link #close()}, so that a client also sees no end of a connection.
 */
public final class SilentLdapServer implements AutoCloseable {

	private static final byte[] LOOPBACK = { 127, 0, 0, 1 };

	private final ServerSocket server;

	private final List<Socket> accepted = new CopyOnWriteArrayList<>();

	/** Starts the server on a free port. */
	public SilentLdapServer() {
		try {
			server = new ServerSocket(0, 50, InetAddress.getByAddress(LOOPBACK));
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The silent LDAP server did not start.", ex);
		}
		Thread.ofPlatform().daemon().name("silent-ldap-server-" + server.getLocalPort()).start(this::acceptEach);
	}

	/** @return the server URL with {@code ldap}, {@code ldap://127.0.0.1:<port>} */
	public String ldapUrl() {
		return "ldap://127.0.0.1:" + server.getLocalPort();
	}

	/** @return the server URL with {@code ldaps}, {@code ldaps://127.0.0.1:<port>} */
	public String ldapsUrl() {
		return "ldaps://127.0.0.1:" + server.getLocalPort();
	}

	/** @return the number of connections that the server accepted */
	public int connections() {
		return accepted.size();
	}

	/** On a busy computer, the server can accept a connection after the client gave up its wait for an answer. */
	public void awaitAConnection() {
		await("a connection to the silent LDAP server").atMost(Duration.ofSeconds(5)).until(() -> !accepted.isEmpty());
	}

	/** Stops the server and closes each accepted connection. */
	@Override
	public void close() {
		UncheckedIOException failure = null;
		try {
			server.close();
		}
		catch (IOException ex) {
			failure = new UncheckedIOException("The silent LDAP server did not stop.", ex);
		}
		for (Socket socket : accepted) {
			try {
				socket.close();
			}
			catch (IOException ex) {
				if (failure == null) {
					failure = new UncheckedIOException("A connection of the silent LDAP server did not close.", ex);
				}
				else {
					failure.addSuppressed(ex);
				}
			}
		}
		if (failure != null) {
			throw failure;
		}
	}

	/** Accepts each connection until {@link #close()} closes the server socket, and never reads or writes. */
	private void acceptEach() {
		while (!server.isClosed()) {
			Socket socket;
			try {
				socket = server.accept();
			}
			catch (IOException ex) {
				// The close of the server socket ends the wait of accept: the server stops.
				return;
			}
			accepted.add(socket);
			if (server.isClosed()) {
				// A connection that came while close() ran: it closes here, because close() can have missed it.
				try {
					socket.close();
				}
				catch (IOException ex) {
					return;
				}
			}
		}
	}

}
