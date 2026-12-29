package io.opencelium.core.config.mongo;

import com.mongodb.client.MongoClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.OpenCeliumProperties;

@Configuration(proxyBeanMethods = false)
public final class MongoConfig {

	@Bean
	MongoConnectionResolver mongoConnectionResolver(OpenCeliumProperties properties, Environment environment) {
		return StaticMongoConnectionResolver.from(properties, environment);
	}

	@Bean
	MongoClientFactory mongoClientFactory() {
		// Before the factory makes a client: the driver would log stored values with a failed command.
		MongoDriverFailureLogFilter.install();
		return new MongoClientFactory();
	}

	@Bean
	MongoStartupPing mongoStartupPing() {
		return new MongoStartupPing();
	}

	// The factory closes the client, so Spring must not close it a second time.
	@Bean(destroyMethod = "")
	MongoClient mongoClient(MongoConnectionResolver resolver, MongoClientFactory factory, MongoStartupPing ping) {
		MongoConnection system = resolver.resolve(TenantId.SYSTEM);
		ping.verify(system);
		return factory.clientFor(system);
	}

	@Bean
	MongoDatabaseFactory mongoDatabaseFactory(MongoClient client, MongoConnectionResolver resolver) {
		return MongoClientFactory.databaseFactory(client, resolver.resolve(TenantId.SYSTEM).databaseName());
	}

	@Bean
	MongoTemplate mongoTemplate(MongoDatabaseFactory databaseFactory) {
		return new MongoTemplate(databaseFactory);
	}

}
