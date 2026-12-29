package io.opencelium.core.setup.mongo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.Objects;

import io.opencelium.core.config.mongo.StaticMongoConnectionResolver;

public final class MongoDetector {

	public static final String DEFAULT_HOST = "localhost";

	public static final int DEFAULT_PORT = 27017;

	private static final Duration TIMEOUT = Duration.ofMillis(500);

	private final String host;

	private final int port;

	public MongoDetector() {
		this(DEFAULT_HOST, DEFAULT_PORT);
	}

	public MongoDetector(String host, int port) {
		this.host = Objects.requireNonNull(host, "host");
		this.port = port;
	}

	public boolean localServerListens() {
		try (var socket = new Socket()) {
			socket.connect(new InetSocketAddress(host, port), (int) TIMEOUT.toMillis());
			return true;
		}
		catch (IOException ex) {
			return false;
		}
	}

	public String localUri() {
		return "mongodb://" + host + ":" + port + "/" + StaticMongoConnectionResolver.DEFAULT_DATABASE;
	}

	public String address() {
		return host + ":" + port;
	}

}
