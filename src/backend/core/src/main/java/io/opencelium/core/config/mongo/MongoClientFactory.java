package io.opencelium.core.config.mongo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.UuidRepresentation;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

public final class MongoClientFactory implements AutoCloseable {

	/**
	 * At {@code DEBUG}, the driver writes each command and each reply to the log, for example with password hashes and
	 * wrapped keys. It takes 0 as no limit, so 1 is the smallest length that cuts each document.
	 */
	private static final int DRIVER_LOG_DOCUMENT_LENGTH = 1;

	private final Map<MongoClientSettings, MongoClient> clients = new ConcurrentHashMap<>();

	public MongoClient clientFor(MongoConnection connection) {
		return clients.computeIfAbsent(connection.clusterKey(), key -> MongoClients.create(settings(connection)));
	}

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
