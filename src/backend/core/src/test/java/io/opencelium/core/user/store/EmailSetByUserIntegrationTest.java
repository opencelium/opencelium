package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The mark of an email that the OpenCelium user set itself, against the real database. The change of the own email
 * sets the mark. A change of the email by an admin clears it, also when the admin removes the email, and a change of
 * only the roles or the lock keeps it. When core writes the values of the user before an admin change back, the mark
 * of the email comes back too. The email link of an OIDC login adds no OIDC link to a user with the mark. A user
 * document without the field, as each user before the mark has it, reads as a user without the mark.
 */
@MongoIntegrationTest
class EmailSetByUserIntegrationTest {

	private static final String HASH = "{bcrypt}compared";

	private static final String ISSUER = "https://idp.example.com/realms/oc";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, EmailSetByUserIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	UserRepository repository;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

	@Test
	void replaceOwnEmailMarksTheEmailAsSetByTheUserWhenItWritesTheEmail() {
		UserDocument user = store(false);

		long matched = inTenant(() -> repository.replaceOwnEmail(user.id(), HASH, newEmail()));

		assertThat(matched).isEqualTo(1);
		assertThat(stored(user.id()).emailSetByUser()).as("the mark of the email").isTrue();
	}

	@Test
	void changeFieldsClearsTheMarkWhenAnAdminChangesTheEmail() {
		UserDocument user = store(true);
		String email = newEmail();

		inTenant(() -> repository.changeFields(user.id(), new UserChange(true, email, null, null)));

		UserDocument after = stored(user.id());
		assertThat(after.email()).isEqualTo(email);
		assertThat(after.emailSetByUser()).as("the mark of the email").isFalse();
	}

	@Test
	void changeFieldsClearsTheMarkWhenAnAdminRemovesTheEmail() {
		UserDocument user = store(true);

		inTenant(() -> repository.changeFields(user.id(), new UserChange(true, null, null, null)));

		UserDocument after = stored(user.id());
		assertThat(after.email()).isNull();
		assertThat(after.emailSetByUser()).as("the mark of the email").isFalse();
	}

	@Test
	void changeFieldsKeepsTheMarkWhenAnAdminChangesOnlyTheRolesAndTheLock() {
		UserDocument user = store(true);

		inTenant(() -> repository.changeFields(user.id(), new UserChange(false, null, Set.of(Roles.ADMIN), true)));

		UserDocument after = stored(user.id());
		assertThat(after.email()).isEqualTo(user.email());
		assertThat(after.emailSetByUser()).as("the mark of the email").isTrue();
	}

	@Test
	void restoreFieldsIfUnchangedGivesTheMarkBackWhenItWritesTheEmailBeforeTheChangeBack() {
		UserDocument user = store(true);
		UserChange change = new UserChange(true, newEmail(), null, null);
		UserDocument before = inTenant(() -> repository.changeFields(user.id(), change)).orElseThrow();

		long restored = inTenant(() -> repository.restoreFieldsIfUnchanged(user.id(), change, before));

		assertThat(restored).isEqualTo(1);
		UserDocument after = stored(user.id());
		assertThat(after.email()).isEqualTo(user.email());
		assertThat(after.emailSetByUser()).as("the mark of the email").isTrue();
	}

	@Test
	void addOidcLinkIfUnlockedChangesNoUserWhenTheUserSetTheEmailItself() {
		UserDocument user = store(true);
		UserDocument before = stored(user.id());

		long matched = inTenant(() -> repository.addOidcLinkIfUnlocked(user.id(), user.email(),
				new UserDocument.OidcLink(ISSUER, UUID.randomUUID().toString())));

		assertThat(matched).isZero();
		assertThat(stored(user.id())).isEqualTo(before);
	}

	@Test
	void addOidcLinkIfUnlockedAddsTheLinkWhenTheUserDocumentHasNoFieldOfTheMark() {
		UserDocument user = store(false);
		mongo.updateFirst(new Query(where(UserDocument.ID).is(user.id())),
				new Update().unset(UserDocument.EMAIL_SET_BY_USER), UserDocument.class);
		assertThat(mongo.getCollection(UserDocument.COLLECTION)
			.countDocuments(new Document(UserDocument.EMAIL_SET_BY_USER, new Document("$exists", true))
				.append(UserDocument.USERNAME, user.username())))
			.as("the user documents of the user with the field of the mark")
			.isZero();
		UserDocument.OidcLink link = new UserDocument.OidcLink(ISSUER, UUID.randomUUID().toString());

		long matched = inTenant(() -> repository.addOidcLinkIfUnlocked(user.id(), user.email(), link));

		assertThat(matched).isEqualTo(1);
		UserDocument after = inTenant(() -> repository.findById(user.id())).orElseThrow();
		assertThat(after.emailSetByUser()).as("the mark of the email").isFalse();
		assertThat(after.oidcLinks()).containsExactly(link);
	}

	/** Stores a local user with an email that no other case uses, with or without the mark of the email. */
	private UserDocument store(boolean emailSetByUser) {
		String username = "mark-" + UUID.randomUUID();
		UserDocument user = new UserDocument(null, TenantId.SELF_HOST.value(), username, username + "@example.com", HASH,
				Set.of(Roles.MEMBER), false, Instant.parse("2026-12-18T09:00:00Z"), List.of(), null, null,
				emailSetByUser);
		return inTenant(() -> documents.insert(user));
	}

	private static String newEmail() {
		return "new-" + UUID.randomUUID() + "@example.com";
	}

	private <T> T inTenant(Supplier<T> step) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, step);
	}

	/** Reads with the plain template, as the document is stored. */
	private UserDocument stored(String id) {
		UserDocument user = mongo.findById(id, UserDocument.class);
		assertThat(user).as("the user %s", id).isNotNull();
		return user;
	}

}
