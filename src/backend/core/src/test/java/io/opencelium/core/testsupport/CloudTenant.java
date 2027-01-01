package io.opencelium.core.testsupport;

import java.text.ParseException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Set;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

/**
 * A tenant of the cloud mode with 1 stored OpenCelium user, who has the role {@code MEMBER}. The session JWT comes from the
 * fixture, because the cloud mode has no login of core.
 * <p>
 * The cloud mode knows no database of a tenant yet. So a test gives the application the databases of
 * {@link #databasesFor}: the database of the test class is the system database, and each tenant has a database of its own,
 * whose name starts with the name of the system database. {@link LocalMongo} drops only the system database, so the test
 * class calls {@link #dropTheDatabases} after its last test.
 *
 * @param sessionJwt the session JWT of the member, valid for 15 minutes on the clock of the application
 */
public record CloudTenant(TenantId id, String sessionJwt) {

	/**
	 * Makes the tenant with its member.
	 *
	 * @param application an application in the cloud mode with the databases of {@link #databasesFor}
	 * @param tenant      a tenant ID that no other test of the class uses, so that each test has empty databases
	 */
	public static CloudTenant withAMember(ApplicationContext application, String tenant) {
		TenantId id = TenantId.of(tenant);
		UserDocument member = UserFixture.aUserWithoutPassword("member-of-" + tenant)
			.withRoles(Roles.MEMBER)
			.ofTenant(id)
			.storeIn(application.getBean(TenantRunner.class), application.getBean(TenantDocuments.class));
		return new CloudTenant(id, SessionJwtFixture.sessionJwt(application.getBean(TokenSignature.class), id, member.id(),
				Set.of(Roles.MEMBER), application.getBean(Clock.class).instant()));
	}

	/** The same member with a session JWT of the current time, because a test moved the clock over the end of the last one. */
	public CloudTenant withANewSessionJwt(ApplicationContext application) {
		try {
			String member = SignedJWT.parse(sessionJwt).getJWTClaimsSet().getSubject();
			return new CloudTenant(id, SessionJwtFixture.sessionJwt(application.getBean(TokenSignature.class), id, member,
					Set.of(Roles.MEMBER), application.getBean(Clock.class).instant()));
		}
		catch (ParseException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** @return the system database and the database of each tenant of the test class */
	public static MongoConnectionResolver databasesFor(Class<?> testClass) {
		return tenant -> {
			String database = databaseOf(tenant, testClass);
			return new MongoConnection(new ConnectionString(LocalMongo.uri(database)), database);
		};
	}

	/** @return the database of this tenant, for the documents that no response shows */
	public MongoTemplate mongo(MongoClient client, Class<?> testClass) {
		return new MongoTemplate(client, databaseOf(id, testClass));
	}

	/** Drops the database of each tenant of the test class. */
	public static void dropTheDatabases(Class<?> testClass) {
		String prefix = LocalMongo.databaseFor(testClass) + "_";
		try (MongoClient client = MongoClients.create(LocalMongo.uriFor(testClass))) {
			client.listDatabaseNames()
				.into(new ArrayList<>())
				.stream()
				.filter(name -> name.startsWith(prefix))
				.forEach(name -> client.getDatabase(name).drop());
		}
	}

	private static String databaseOf(TenantId tenant, Class<?> testClass) {
		String system = LocalMongo.databaseFor(testClass);
		return tenant.equals(TenantId.SYSTEM) ? system : system + "_" + tenant.value();
	}

	/** Without the session JWT, because a failed assertion shows the text of a record. */
	@Override
	public String toString() {
		return "CloudTenant[id=" + id + "]";
	}

}
