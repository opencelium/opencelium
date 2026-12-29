package io.opencelium.core.tenant;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.mongodb.ConnectionString;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredRuns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The tenant-document access makes the indexes of a collection in the database of each tenant. The example is the collection
 * of the run records: its unique index refuses a second open run of a workflow with the choice {@code wait}, and an index in
 * another database refuses nothing.
 * <ul>
 * <li>The first operation for a tenant makes the indexes in the database of this tenant only.</li>
 * <li>While the database cannot make an index, each operation on the collection stops.</li>
 * </ul>
 * The application runs in the cloud mode. The test gives each tenant a database of its own, whose name starts with the name
 * of the system database. Each test uses its own tenants, because the first operation comes 1 time for each tenant.
 */
@MongoIntegrationTest
class TenantIndexesIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, TenantIndexesIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		return tenant -> {
			String database = databaseOf(tenant);
			return new MongoConnection(new ConnectionString(LocalMongo.uri(database)), database);
		};
	}

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	RunService runs;

	@Autowired
	SecretProvider secrets;

	@Autowired
	MongoClient client;

	/** {@link LocalMongo} drops only the system database. */
	@AfterAll
	static void dropTheDatabasesOfTheTenants(@Autowired MongoClient client) {
		client.listDatabaseNames()
			.into(new ArrayList<>())
			.stream()
			.filter(name -> name.startsWith(databaseOf(TenantId.SYSTEM) + "_"))
			.forEach(name -> client.getDatabase(name).drop());
	}

	@Test
	void theFirstOperationMakesTheIndexesOnlyInTheDatabaseOfTheCurrentTenant() {
		TenantId acme = TenantId.of("acme");
		TenantId globex = TenantId.of("globex");

		readTheRunsOf(acme);

		List<Document> ofAcme = indexesOfTheRunsOf(acme);
		assertThat(ofAcme).as("the unique indexes in the database of the first tenant")
			.filteredOn(index -> Boolean.TRUE.equals(index.getBoolean("unique")))
			.isNotEmpty();
		assertThat(indexesOfTheRunsOf(globex)).as("the indexes in the database of the other tenant").isEmpty();
		assertThat(indexesOfTheRunsOf(TenantId.SYSTEM)).as("the indexes in the system database").isEmpty();

		readTheRunsOf(globex);

		assertThat(indexesOfTheRunsOf(globex)).as("the indexes in the database of the other tenant after its first operation")
			.containsExactlyInAnyOrderElementsOf(ofAcme);
		assertThat(indexesOfTheRunsOf(TenantId.SYSTEM)).as("the indexes in the system database").isEmpty();
	}

	/** A view permits each read, but MongoDB makes no index on it. After the removal of the view, the collection is new. */
	@Test
	void eachOperationStopsUntilTheDatabaseMakesTheIndexesWhenItCannotMakeAnIndex() {
		TenantId initech = TenantId.of("initech");
		MongoDatabase database = client.getDatabase(databaseOf(initech));
		database.createView(StoredRuns.COLLECTION, "another_collection", List.of());

		assertThatExceptionOfType(UncategorizedMongoDbException.class).as("the first operation")
			.isThrownBy(() -> readTheRunsOf(initech));
		assertThatExceptionOfType(UncategorizedMongoDbException.class).as("the next operation")
			.isThrownBy(() -> readTheRunsOf(initech));

		database.getCollection(StoredRuns.COLLECTION).drop();
		readTheRunsOf(initech);

		assertThat(indexesOfTheRunsOf(initech)).as("the unique indexes after the correct operation")
			.filteredOn(index -> Boolean.TRUE.equals(index.getBoolean("unique")))
			.isNotEmpty();
	}

	/** With 2 first data keys, a later read can take the wrong one, and the secret does not decrypt. */
	@Test
	void theDatabaseOfATenantRefusesASecondDataKeyOfTheSameVersion() {
		TenantId umbrella = TenantId.of("umbrella");
		tenantRunner.run(umbrella, () -> {
			secrets.store(umbrella, "the first secret".getBytes(StandardCharsets.UTF_8));
		});
		MongoCollection<Document> dataKeys = client.getDatabase(databaseOf(umbrella)).getCollection("keys");
		var second = new Document(dataKeys.find().first());
		second.remove("_id");

		assertThatExceptionOfType(MongoWriteException.class).isThrownBy(() -> dataKeys.insertOne(second))
			.satisfies(ex -> assertThat(ex.getError().getCategory()).isEqualTo(ErrorCategory.DUPLICATE_KEY));
	}

	/** An operation of the run records on the tenant-document access, with the tenant as the current tenant. */
	private void readTheRunsOf(TenantId tenant) {
		tenantRunner.run(tenant, () -> runs.countWaiting(1));
	}

	/** The indexes of the run records in the database of the tenant; empty when the database has no such collection. */
	private List<Document> indexesOfTheRunsOf(TenantId tenant) {
		return client.getDatabase(databaseOf(tenant))
			.getCollection(StoredRuns.COLLECTION)
			.listIndexes()
			.into(new ArrayList<>());
	}

	/** The database of the test class is the system database. */
	private static String databaseOf(TenantId tenant) {
		String system = LocalMongo.databaseFor(TenantIndexesIntegrationTest.class);
		return tenant.equals(TenantId.SYSTEM) ? system : system + "_" + tenant.value();
	}

}
