package io.opencelium.core.config.mongo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.UuidRepresentation;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

/**
 * Hands out one {@link MongoClient} per cluster, so tenants whose databases share a server and login share one
 * connection pool. Owns the clients and closes them on shutdown.
 */
public final class MongoClientFactory implements AutoCloseable {

	/**
	 * The characters of a document in a line of the driver's command log: only the opening brace. The driver reads 0
	 * as no limit, so 1 is the smallest length that cuts each document.
	 */
	private static final int DRIVER_LOG_DOCUMENT_LENGTH = 1;

	private final Map<MongoClientSettings, MongoClient> clients = new ConcurrentHashMap<>();

	public MongoClient clientFor(MongoConnection connection) {
		return clients.computeIfAbsent(connection.clusterKey(), key -> MongoClients.create(settings(connection)));
	}

	/**
	 * The URI wins where it says something; otherwise our defaults apply: UUIDs in the standard binary format (new
	 * data, no legacy readers to stay compatible with) and the application name {@code opencelium-core}, which shows
	 * in the server's connection list.
	 * <p>
	 * The driver's own log holds no document: at {@code DEBUG} it would write each command and each reply, with
	 * password hashes, invoker content and wrapped keys. It still logs the command name, the duration and the outcome.
	 * No URI option can turn this off.
	 */
	static MongoClientSettings.Builder settingsBuilder(MongoConnection connection) {
		var builder = MongoClientSettings.builder().applyConnectionString(connection.connectionString())
				.applyToLoggerSettings(logger -> logger.maxDocumentLength(DRIVER_LOG_DOCUMENT_LENGTH));
		if (connection.connectionString().getUuidRepresentation() == null) {
			builder.uuidRepresentation(UuidRepresentation.STANDARD);
		}
		if (connection.connectionString().getApplicationName() == null) {
			builder.applicationName("opencelium-core");
		}
		return builder;
	}

	/**
	 * The access of core to 1 database of the client. A duplicate-key error from it holds no stored value: the
	 * server's text quotes the values of the unique index, for example a username or an email.
	 */
	public static MongoDatabaseFactory databaseFactory(MongoClient client, String databaseName) {
		var factory = new SimpleMongoClientDatabaseFactory(client, databaseName);
		factory.setExceptionTranslator(new ValueFreeExceptionTranslator());
		return factory;
	}

	private static MongoClientSettings settings(MongoConnection connection) {
		return settingsBuilder(connection).build();
	}

	@Override
	public void close() {
		clients.values().forEach(MongoClient::close);
		clients.clear();
	}

}
