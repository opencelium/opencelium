package io.opencelium.core.auth.session;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MongoDB removes a session record by itself after the end of the session, and an index on the tenant and the
 * OpenCelium user of a session serves the end of each session of 1 OpenCelium user.
 */
@MongoIntegrationTest
class SessionIndexesTest {

	/** The field of the session record with the user ID of the OpenCelium user of the session. */
	private static final String USER_ID = "userId";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SessionIndexesTest.class, () -> dataDir);
	}

	@Autowired
	MongoTemplate mongo;

	@Test
	void indexesHaveATtlIndexOnTheEndOfTheSession() {
		IndexInfo index = mongo.indexOps(SessionRecord.class).getIndexInfo().stream()
				.filter(info -> info.getIndexFields().stream().map(IndexField::getKey).toList()
						.equals(List.of(SessionRecord.ENDS_AT)))
				.findFirst().orElse(null);

		assertThat(index).as("the index on the end of the session").isNotNull();
		assertThat(index.getExpireAfter()).contains(Duration.ZERO);
	}

	/** The end of each session of 1 OpenCelium user finds its session records without a read of the whole tenant. */
	@Test
	void indexesHaveAnIndexOnTheTenantAndTheUserOfTheSession() {
		List<List<String>> keys = mongo.indexOps(SessionRecord.class).getIndexInfo().stream()
				.map(info -> info.getIndexFields().stream().map(IndexField::getKey).toList())
				.toList();

		assertThat(keys).as("the fields of each index of the sessions")
				.anySatisfy(fields -> assertThat(fields).containsExactlyInAnyOrder(TenantDocument.TENANT_ID, USER_ID));
	}

}
