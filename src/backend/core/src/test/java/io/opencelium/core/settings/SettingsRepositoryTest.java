package io.opencelium.core.settings;

import com.mongodb.ReadPreference;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoExceptionTranslator;
import org.springframework.data.mongodb.core.MongoTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SettingsRepositoryTest {

	/// A server without a replica set ignores a read preference, so the test watches what the driver gets.
	@Test
	@SuppressWarnings("unchecked")
	void installationValuesReadsFromThePrimaryWhenTheDatabaseReadsFromASecondary() {
		MongoDatabaseFactory factory = mock(MongoDatabaseFactory.class);
		MongoDatabase database = mock(MongoDatabase.class);
		MongoCollection<Document> secondary = mock(MongoCollection.class);
		MongoCollection<Document> primary = mock(MongoCollection.class);
		FindIterable<Document> found = mock(FindIterable.class, RETURNS_SELF);
		when(factory.getExceptionTranslator()).thenReturn(new MongoExceptionTranslator());
		when(factory.getMongoDatabase()).thenReturn(database);
		when(database.getCollection(SettingsRepository.COLLECTION, Document.class)).thenReturn(secondary);
		when(secondary.getReadPreference()).thenReturn(ReadPreference.secondary());
		when(secondary.withReadPreference(ReadPreference.primary())).thenReturn(primary);
		when(primary.find(any(Bson.class), eq(Document.class))).thenReturn(found);

		assertThat(new SettingsRepository(new MongoTemplate(factory)).installationValues()).isEmpty();

		verify(primary).find(new Document("_id", SettingsRepository.INSTALLATION_ID), Document.class);
	}

}
