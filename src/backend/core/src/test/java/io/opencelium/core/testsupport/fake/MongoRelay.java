package io.opencelium.core.testsupport.fake;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.mongodb.ServerAddress;

import io.opencelium.core.testsupport.LocalMongo;

/**
 * Stands between an application and the MongoDB server of the tests, on a free port of 127.0.0.1. It gives each byte to the
 * other side without a change, until a test takes the database away from the application:
 * <ul>
 * <li>{@link #freeze()}: the connections stay open and no byte goes through, so a call of the application never ends, as
 * with a server that does not answer.</li>
 * <li>{@link #cut()}: each connection ends, so a call of the application fails, as with a server that is down.</li>
 * </ul>
 * The other connections to the MongoDB server do not change. A test class uses it with
 * {@link LocalMongo#uriThrough(int, Class)}. The relay runs until the end of the JVM, because the application of a test
 * class can live longer than its last test.
 */
public final class MongoRelay {

	private enum State {

		OPEN, FROZEN, CUT

	}

	private static final byte[] LOOPBACK = { 127, 0, 0, 1 };

	private static final int BUFFER_SIZE = 16_384;

	private final ServerAddress database = LocalMongo.serverAddress();

	private final ServerSocket server;

	private final Set<Socket> connections = ConcurrentHashMap.newKeySet();

	/** Guarded by this object. */
	private State state = State.OPEN;

	/** Starts the relay on a free port, and each byte goes through. */
	public MongoRelay() {
		try {
			server = new ServerSocket(0, 50, InetAddress.getByAddress(LOOPBACK));
		}
		catch (IOException ex) {
			throw new UncheckedIOException("The relay to MongoDB did not start.", ex);
		}
		Thread.ofVirtual().start(this::acceptEach);
	}

	public int port() {
		return server.getLocalPort();
	}

	/** Holds each byte from now on. The held bytes go through after {@link #restore()}. */
	public void freeze() {
		change(State.FROZEN);
	}

	/** Closes each connection, and each new one at its first byte. */
	public void cut() {
		change(State.CUT);
		connections.forEach(MongoRelay::close);
	}

	/** Lets each byte through again, also the held ones, and accepts new connections. */
	public void restore() {
		change(State.OPEN);
	}

	private synchronized void change(State next) {
		state = next;
		notifyAll();
	}

	private void acceptEach() {
		while (true) {
			try {
				Socket application = server.accept();
				Thread.ofVirtual().start(() -> connect(application));
			}
			catch (IOException ex) {
				throw new UncheckedIOException("The relay to MongoDB stopped.", ex);
			}
		}
	}

	private void connect(Socket application) {
		try {
			Socket mongo = new Socket(database.getHost(), database.getPort());
			connections.add(application);
			connections.add(mongo);
			Thread.ofVirtual().start(() -> relay(application, mongo));
			relay(mongo, application);
		}
		catch (IOException noServer) {
			close(application);
		}
	}

	/** Gives the bytes of 1 direction to the other side until 1 of the 2 connections ends. */
	private void relay(Socket from, Socket to) {
		try {
			InputStream in = from.getInputStream();
			OutputStream out = to.getOutputStream();
			byte[] buffer = new byte[BUFFER_SIZE];
			for (int length = in.read(buffer); length >= 0 && awaitTheWay(); length = in.read(buffer)) {
				out.write(buffer, 0, length);
				out.flush();
			}
		}
		catch (IOException closed) {
			// The other side, or a cut of the test, closed the connection.
		}
		finally {
			connections.remove(from);
			connections.remove(to);
			close(from);
			close(to);
		}
	}

	/** @return {@code false} when the connection must end */
	private synchronized boolean awaitTheWay() {
		try {
			while (state == State.FROZEN) {
				wait();
			}
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
		return state == State.OPEN;
	}

	private static void close(Socket socket) {
		try {
			socket.close();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("A connection of the relay to MongoDB did not close.", ex);
		}
	}

}
