package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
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
import io.opencelium.core.user.UserIdMatch;
import io.opencelium.core.user.UsernameLookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The username lookup gives the username of each OpenCelium user of the current tenant by its user ID, for a set of user
 * IDs. A user ID without a user of the current tenant has no entry in the result: an ID that no user has, a text that
 * is no ID of the database, and the ID of a user of another tenant in the same database. A user ID that the caller
 * gives 2 times gives 1 entry, and no user ID gives an empty result. Without a current tenant the lookup stops.
 * <p>
 * The lookup also gives the user ID of 1 OpenCelium user of the current tenant by a text that is its username or its
 * email. The username is case-sensitive, and the email is not. A locked user is found too. A user of another tenant is
 * unknown, by its username and by its email, and its username does not make the email of a user of the current tenant
 * ambiguous. A text that is the username of 1 user and the email of another is ambiguous, also when the 2 differ only in
 * upper case and lower case. A user whose username is its own email is found.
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

	@Test
	void userIdOfGivesTheUserIdWhenTheTextIsTheUsername() {
		UserDocument user = storeUser();
		storeUser();

		UserIdMatch match = asSelfHost(() -> service.userIdOf(user.username()));

		assertThat(match).as("the lookup of the username").isEqualTo(new UserIdMatch.Found(user.id()));
	}

	@Test
	void userIdOfGivesUnknownWhenTheUsernameDiffersInCase() {
		UserDocument user = storeUser();
		String upperCase = user.username().toUpperCase(Locale.ROOT);
		assertThat(upperCase).as("the username in upper case").isNotEqualTo(user.username());

		UserIdMatch match = asSelfHost(() -> service.userIdOf(upperCase));

		assertThat(match).as("the lookup of the username in upper case").isEqualTo(new UserIdMatch.Unknown());
	}

	@Test
	void userIdOfGivesTheUserIdWhenTheTextIsTheEmailInUpperCase() {
		String email = newEmail();
		UserDocument user = storeUserWithEmail(email);
		storeUserWithEmail(newEmail());

		UserIdMatch match = asSelfHost(() -> service.userIdOf(email.toUpperCase(Locale.ROOT)));

		assertThat(match).as("the lookup of the email in upper case").isEqualTo(new UserIdMatch.Found(user.id()));
	}

	@Test
	void userIdOfGivesUnknownWhenNoUserHasTheTextAsItsUsernameOrItsEmail() {
		storeUserWithEmail(newEmail());

		UserIdMatch unknownUsername = asSelfHost(() -> service.userIdOf("user" + randomHex()));
		UserIdMatch unknownEmail = asSelfHost(() -> service.userIdOf(newEmail()));

		assertThat(unknownUsername).as("the lookup of an unknown username").isEqualTo(new UserIdMatch.Unknown());
		assertThat(unknownEmail).as("the lookup of an unknown email").isEqualTo(new UserIdMatch.Unknown());
	}

	@Test
	void userIdOfGivesUnknownWhenTheUserIsOfAnotherTenant() {
		storeUser();
		UserDocument userOfAnotherTenant = storeUserOfAnotherTenant("user" + randomHex(), newEmail());

		UserIdMatch byUsername = asSelfHost(() -> service.userIdOf(userOfAnotherTenant.username()));
		UserIdMatch byEmail = asSelfHost(() -> service.userIdOf(userOfAnotherTenant.email()));

		assertThat(byUsername).as("the lookup of the username of a user of another tenant")
			.isEqualTo(new UserIdMatch.Unknown());
		assertThat(byEmail).as("the lookup of the email of a user of another tenant")
			.isEqualTo(new UserIdMatch.Unknown());
	}

	@Test
	void userIdOfGivesTheUserIdWhenAUserOfAnotherTenantHasTheEmailAsItsUsername() {
		String email = newEmail();
		UserDocument user = storeUserWithEmail(email);
		storeUserOfAnotherTenant(email, null);

		UserIdMatch match = asSelfHost(() -> service.userIdOf(email));

		assertThat(match).as("the lookup of the email").isEqualTo(new UserIdMatch.Found(user.id()));
	}

	@Test
	void userIdOfGivesAmbiguousWhenTheUsernameIsTheEmailOfAnotherUser() {
		String text = newEmail();
		storeUserNamed(text);
		storeUserWithEmail(text);

		UserIdMatch match = asSelfHost(() -> service.userIdOf(text));

		assertThat(match).as("the lookup of a username that is the email of another user")
			.isEqualTo(new UserIdMatch.Ambiguous());
	}

	/**
	 * The username in upper case is the email of the other user, because the email is not case-sensitive. The email in
	 * lower case is no username, because the username is case-sensitive.
	 */
	@Test
	void userIdOfGivesAmbiguousWhenTheUsernameIsTheEmailOfAnotherUserInAnotherCase() {
		String email = newEmail();
		String upperCaseUsername = email.toUpperCase(Locale.ROOT);
		storeUserNamed(upperCaseUsername);
		UserDocument userWithTheEmail = storeUserWithEmail(email);

		UserIdMatch byUsername = asSelfHost(() -> service.userIdOf(upperCaseUsername));
		UserIdMatch byEmail = asSelfHost(() -> service.userIdOf(email));

		assertThat(byUsername).as("the lookup of the username in upper case").isEqualTo(new UserIdMatch.Ambiguous());
		assertThat(byEmail).as("the lookup of the email in lower case")
			.isEqualTo(new UserIdMatch.Found(userWithTheEmail.id()));
	}

	@Test
	void userIdOfGivesTheUserIdWhenTheUsernameIsTheEmailOfTheSameUser() {
		String text = newEmail();
		UserDocument user = UserFixture.aUserWithoutPassword(text).withEmail(text).storeIn(tenantRunner, documents);

		UserIdMatch match = asSelfHost(() -> service.userIdOf(text));

		assertThat(match).as("the lookup of a username that is the email of the same user")
			.isEqualTo(new UserIdMatch.Found(user.id()));
	}

	@Test
	void userIdOfGivesTheUserIdWhenTheUserIsLocked() {
		String email = newEmail();
		UserDocument user = UserFixture.aUserWithoutPassword("user" + randomHex()).withEmail(email).locked()
			.storeIn(tenantRunner, documents);

		UserIdMatch byUsername = asSelfHost(() -> service.userIdOf(user.username()));
		UserIdMatch byEmail = asSelfHost(() -> service.userIdOf(email));

		assertThat(byUsername).as("the lookup of the username of a locked user")
			.isEqualTo(new UserIdMatch.Found(user.id()));
		assertThat(byEmail).as("the lookup of the email of a locked user").isEqualTo(new UserIdMatch.Found(user.id()));
	}

	@Test
	void userIdOfThrowsNoCurrentTenantExceptionWhenNoTenantIsBound() {
		UserDocument user = storeUser();

		assertThatExceptionOfType(NoCurrentTenantException.class)
			.isThrownBy(() -> service.userIdOf(user.username()));
	}

	/** Stores a user of the self-host tenant with a username that no other case uses, as core stores a user. */
	private UserDocument storeUser() {
		return storeUserNamed("user" + randomHex());
	}

	/** Stores a user of the self-host tenant with the username and no email, as core stores a user. */
	private UserDocument storeUserNamed(String username) {
		return UserFixture.aUserWithoutPassword(username).storeIn(tenantRunner, documents);
	}

	/**
	 * Stores a user of the self-host tenant with the email and a username that no other case uses, as core stores a
	 * user.
	 */
	private UserDocument storeUserWithEmail(String email) {
		return UserFixture.aUserWithoutPassword("user" + randomHex()).withEmail(email).storeIn(tenantRunner,
				documents);
	}

	/** Writes with the plain template: in the self-host mode no work runs for another tenant. */
	private UserDocument storeUserOfAnotherTenant() {
		return storeUserOfAnotherTenant("user" + randomHex(), null);
	}

	/**
	 * Writes with the plain template: in the self-host mode no work runs for another tenant.
	 *
	 * @param email the email, or {@code null} for a user without one
	 */
	private UserDocument storeUserOfAnotherTenant(String username, String email) {
		return mongo.insert(new UserDocument(null, OTHER_TENANT, username, email, null, Set.of(), false,
				Instant.now()));
	}

	/** An email in lower case that no other case uses. */
	private static String newEmail() {
		return "mail" + randomHex() + "@example.com";
	}

	private <T> T asSelfHost(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, step);
	}

	private static String randomHex() {
		return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

}
