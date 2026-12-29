package io.opencelium.core.secrets.keys;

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

	public static boolean existsAny(MongoConnection connection) {
		try (MongoClient client = MongoClients.create(MongoStartupPing.checkSettings(connection))) {
			return client.getDatabase(connection.databaseName()).getCollection(WrappedDek.COLLECTION).find()
					.projection(Projections.include("_id")).limit(1).first() != null;
		}
	}

}
