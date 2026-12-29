package io.opencelium.core.secrets.keys;

import com.mongodb.ReadPreference;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.Projections;
import org.springframework.modulith.NamedInterface;

import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoStartupPing;

@NamedInterface(name = "root-key", propagate = false)
public final class WrappedDekProbe {

	private WrappedDekProbe() {
	}

	public static StoredDataKeys check(MongoConnection connection, RootKeyResolver masterKey) {
		return !existsAny(connection) ? StoredDataKeys.NONE
				: masterKey.load().isEmpty() ? StoredDataKeys.NO_MASTER_KEY : StoredDataKeys.READABLE;
	}

	private static boolean existsAny(MongoConnection connection) {
		try (MongoClient client = MongoClients.create(MongoStartupPing.checkSettings(connection))) {
			// A secondary that is behind can miss the DEK, and the setup then makes a second master key.
			return client.getDatabase(connection.databaseName()).getCollection(WrappedDek.COLLECTION)
					.withReadPreference(ReadPreference.primary())
					.find().projection(Projections.include("_id")).limit(1).first() != null;
		}
	}

}
