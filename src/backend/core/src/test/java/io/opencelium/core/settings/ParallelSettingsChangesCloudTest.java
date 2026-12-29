package io.opencelium.core.settings;

import java.nio.file.Path;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.CloudTenant;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

@MongoIntegrationTest
class ParallelSettingsChangesCloudTest extends ParallelSettingsChanges {

	private static final CloudTenant TENANT = new CloudTenant(TenantId.of("acme"), "no session JWT");

	@TempDir
	static Path dataDir;

	private static MongoClient client;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, ParallelSettingsChangesCloudTest.class, () -> dataDir);
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		return CloudTenant.databasesFor(ParallelSettingsChangesCloudTest.class);
	}

	@Autowired
	MongoTemplate mongo;

	@BeforeAll
	static void connect() {
		client = MongoClients.create(LocalMongo.uriFor(ParallelSettingsChangesCloudTest.class));
	}

	@AfterAll
	static void dropTheDatabases() {
		client.close();
		CloudTenant.dropTheDatabases(ParallelSettingsChangesCloudTest.class);
	}

	@Override
	TenantId tenant() {
		return TENANT.id();
	}

	@Override
	MongoTemplate databaseOf(SettingOwner owner) {
		return switch (owner) {
			case INSTALLATION -> mongo;
			case TENANT -> TENANT.mongo(client, ParallelSettingsChangesCloudTest.class);
		};
	}

}
