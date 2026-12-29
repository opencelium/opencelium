package io.opencelium.core.secrets.keys;

import java.util.Arrays;
import java.util.Optional;

import com.mongodb.ReadPreference;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.Sorts;
import org.bson.Document;
import org.springframework.data.mapping.MappingException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.modulith.NamedInterface;

import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoStartupPing;
import io.opencelium.core.config.mongo.StoredDocuments;

@NamedInterface(name = "root-key", propagate = false)
public final class WrappedDekProbe {

	public static final String COLLECTION = WrappedDek.COLLECTION;

	private WrappedDekProbe() {
	}

	/** Tries the oldest data key, as {@link KeyStartupCanary} does at the start. */
	public static StoredDataKeys check(MongoConnection connection, RootKeyResolver masterKey) {
		try (MongoClient client = MongoClients.create(MongoStartupPing.checkSettings(connection))) {
			// A secondary that is behind can miss the DEK, and the setup then makes a second master key.
			Document oldest = client.getDatabase(connection.databaseName()).getCollection(WrappedDek.COLLECTION)
					.withReadPreference(ReadPreference.primary())
					.find().sort(Sorts.ascending(WrappedDek.CREATED_AT)).first();
			if (oldest == null) {
				return StoredDataKeys.NONE;
			}
			Optional<RootKey> found = masterKey.load();
			if (found.isEmpty()) {
				return StoredDataKeys.NO_MASTER_KEY;
			}
			try (RootKey rootKey = found.get()) {
				MongoConverter converter = new MongoTemplate(client, connection.databaseName()).getConverter();
				return unwrap(rootKey, oldest, converter);
			}
		}
	}

	private static StoredDataKeys unwrap(RootKey rootKey, Document stored, MongoConverter converter) {
		try {
			WrappedDek wrapped = StoredDocuments.read(converter, WrappedDek.class, stored);
			Arrays.fill(new DekWrapper().unwrap(rootKey, wrapped), (byte) 0);
			return StoredDataKeys.READABLE;
		}
		catch (WrongKeyException ex) {
			return StoredDataKeys.OTHER_MASTER_KEY;
		}
		catch (MappingException | IllegalArgumentException ex) {
			return StoredDataKeys.DAMAGED;
		}
	}

}
