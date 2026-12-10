package io.opencelium.core.user;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.NoCurrentTenantException;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The username lookup gives the username of each OpenCelium user of the current tenant by its user ID, for a set of user
 * IDs. A user ID without a user of the current tenant has no entry in the result: an ID that no user has, a text that
 * is no ID of the database, and the ID of a user of another tenant in the same database. A user ID that the caller
 * gives 2 times gives 1 entry, and no user ID gives an empty result. Without a current tenant the lookup stops.
 * <p>
 * Each lookup runs through the tenant runner for the self-host tenant, as a request runs it. A user of another tenant
 * is written with the plain template: in the self-host mode the tenant runner runs no other tenant.
 */
@MongoIntegrationTest
class UsernameLookupIntegrationTest {

	private static final String OTHER_TENANT = "tenant-a";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UsernameLookupIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	UsernameLookup service;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

	@Test
	void usernamesOfGivesTheUsernameOfEachUserIdWhenTheUsersAreOfTheCurrentTenant() {
		UserDocument first = storeUser();
		UserDocument second = storeUser();
		UserDocument notAsked = storeUser();

		Map<String, String> usernames = asSelfHost(() -> service.usernamesOf(List.of(first.id(), second.id())));

		assertThat(usernames).as("the usernames by user ID").isEqualTo(
				Map.of(first.id(), first.username(), second.id(), second.username()));
		assertThat(usernames).as("the usernames by user ID").doesNotContainKey(notAsked.id());
	}

	@Test
	void usernamesOfGivesOneEntryWhenAUserIdIsGivenTwice() {
		UserDocument user = storeUser();

		Map<String, String> usernames = asSelfHost(() -> service.usernamesOf(List.of(user.id(), user.id())));

		assertThat(usernames).as("the usernames by user ID").isEqualTo(Map.of(user.id(), user.username()));
	}

	@Test
	void usernamesOfLeavesOutAUserIdWhenNoUserHasIt() {
		UserDocument user = storeUser();
		String unknownId = new ObjectId().toHexString();
		String noDatabaseId = "no-user-" + randomHex();

		Map<String, String> usernames = asSelfHost(
				() -> service.usernamesOf(List.of(unknownId, user.id(), noDatabaseId)));

		assertThat(usernames).as("the usernames by user ID").isEqualTo(Map.of(user.id(), user.username()));
	}

	@Test
	void usernamesOfLeavesOutTheUserIdWhenTheUserIsOfAnotherTenant() {
		UserDocument user = storeUser();
		UserDocument userOfAnotherTenant = storeUserOfAnotherTenant();
		assertThat(userOfAnotherTenant.id()).as("the ID of the user of the other tenant").isNotNull();

		Map<String, String> usernames = asSelfHost(
				() -> service.usernamesOf(Set.of(user.id(), userOfAnotherTenant.id())));

		assertThat(usernames).as("the usernames by user ID").isEqualTo(Map.of(user.id(), user.username()));
	}

	@Test
	void usernamesOfGivesAnEmptyMapWhenNoUserIdIsGiven() {
		storeUser();

		Map<String, String> usernames = asSelfHost(() -> service.usernamesOf(List.of()));

		assertThat(usernames).as("the usernames by user ID").isEmpty();
	}

	@Test
	void usernamesOfThrowsNoCurrentTenantExceptionWhenNoTenantIsBound() {
		UserDocument user = storeUser();

		assertThatExceptionOfType(NoCurrentTenantException.class)
			.isThrownBy(() -> service.usernamesOf(List.of(user.id())));
	}

	/** Stores a user of the self-host tenant with a username that no other case uses, as core stores a user. */
	private UserDocument storeUser() {
		return UserFixture.aUserWithoutPassword("user" + randomHex()).storeIn(tenantRunner, documents);
	}

	/** Writes with the plain template: in the self-host mode no work runs for another tenant. */
	private UserDocument storeUserOfAnotherTenant() {
		return mongo.insert(new UserDocument(null, OTHER_TENANT, "user" + randomHex(), null, null, Set.of(), false,
				Instant.now()));
	}

	private <T> T asSelfHost(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, step);
	}

	private static String randomHex() {
		return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

}
