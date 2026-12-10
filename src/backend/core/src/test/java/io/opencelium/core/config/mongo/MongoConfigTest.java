package io.opencelium.core.config.mongo;

import java.nio.file.Path;

import ch.qos.logback.classic.LoggerContext;
import com.mongodb.client.MongoClient;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.mongodb.autoconfigure.MongoConnectionDetails;
import org.springframework.boot.mongodb.autoconfigure.MongoProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@MongoIntegrationTest
class MongoConfigTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, MongoConfigTest.class, () -> dataDir);
	}

	@Autowired
	ApplicationContext context;

	@Autowired
	MongoTemplate mongoTemplate;

	@Test
	void bootsOwnMongoAutoConfigurationIsNotActive() {
		assertThat(context.getBeansOfType(MongoProperties.class)).isEmpty();
		assertThat(context.getBeansOfType(MongoConnectionDetails.class)).isEmpty();
		assertThat(context.getBeansOfType(MongoClient.class)).hasSize(1);
	}

	@Test
	void templateWritesAndReadsInTheConfiguredDatabase() {
		mongoTemplate.insert(new Document("probe", 42), "probes");

		assertThat(mongoTemplate.getDb().getName()).isEqualTo(LocalMongo.databaseFor(MongoConfigTest.class));
		assertThat(mongoTemplate.findAll(Document.class, "probes")).singleElement()
				.satisfies(document -> assertThat(document.get("probe")).isEqualTo(42));
	}

	@Test
	void templateGivesADuplicateKeyErrorWithoutTheValueWhenAnInsertMeetsAUniqueIndex() {
		String marker = "marker-93e0aa@example.com";
		mongoTemplate.indexOps("emails").createIndex(new Index().on("email", Sort.Direction.ASC).unique());
		mongoTemplate.insert(new Document("email", marker), "emails");

		assertThatExceptionOfType(DuplicateKeyException.class)
			.isThrownBy(() -> mongoTemplate.insert(new Document("email", marker), "emails"))
			.withMessageNotContaining(marker)
			.withNoCause();
	}

	@Test
	void applicationLogFiltersTheErrorTextOfTheMongoDriver() {
		var logging = (LoggerContext) LoggerFactory.getILoggerFactory();

		assertThat(logging.getTurboFilterList()).hasAtLeastOneElementOfType(MongoDriverFailureLogFilter.class);
	}

}
