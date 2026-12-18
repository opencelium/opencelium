package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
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
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The conditions of the 2 conditional writes of the own account against the real database: each writes only while the
 * user is still local, is not locked, and still has the password hash that the caller compared. A write that one of
 * these conditions refuses matches no user and changes nothing. The conditions are the guard against a request that
 * compared the old password and writes after an admin replaced the password or locked the user. The unique index of the
 * emails refuses the write of an email that another user of the tenant took after the check of the caller.
 */
@MongoIntegrationTest
class OwnAccountWriteConditionIntegrationTest {

	private static final String HASH = "{bcrypt}compared";

	private static final String OTHER_HASH = "{bcrypt}other";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OwnAccountWriteConditionIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	UserRepository repository;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

	/** The 2 conditional writes of the own account: the new value is a password hash, or an email. */
	enum OwnWrite {

		PASSWORD_HASH {
			@Override
			long write(UserRepository repository, String id, String comparedHash) {
				return repository.replaceOwnPasswordHash(id, comparedHash, "{bcrypt}written");
			}

			@Override
			Object valueOf(UserDocument user) {
				return user.passwordHash();
			}

			@Override
			Object writtenValue() {
				return "{bcrypt}written";
			}
		},

		EMAIL {
			@Override
			long write(UserRepository repository, String id, String comparedHash) {
				return repository.replaceOwnEmail(id, comparedHash, "written@example.com");
			}

			@Override
			Object valueOf(UserDocument user) {
				return user.email();
			}

			@Override
			Object writtenValue() {
				return "written@example.com";
			}
		};

		abstract long write(UserRepository repository, String id, String comparedHash);

		abstract Object valueOf(UserDocument user);

		abstract Object writtenValue();

	}

	@ParameterizedTest
	@EnumSource(OwnWrite.class)
	void writeChangesOnlyTheValueWhenTheUserIsLocalNotLockedAndHasTheComparedHash(OwnWrite write) {
		UserDocument user = store(false, false);
		UserDocument before = stored(user.id());

		long matched = inTenant(() -> write.write(repository, user.id(), HASH));

		assertThat(matched).isEqualTo(1);
		UserDocument after = stored(user.id());
		assertThat(write.valueOf(after)).isEqualTo(write.writtenValue());
		assertThat(after).usingRecursiveComparison()
			.ignoringFields(write == OwnWrite.PASSWORD_HASH ? new String[] { "passwordHash" }
					: new String[] { "email", "emailSetByUser" })
			.isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(OwnWrite.class)
	void writeMatchesNoUserWhenTheUserIsLocked(OwnWrite write) {
		UserDocument user = store(true, false);
		UserDocument before = stored(user.id());

		long matched = inTenant(() -> write.write(repository, user.id(), HASH));

		assertThat(matched).isZero();
		assertThat(stored(user.id())).isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(OwnWrite.class)
	void writeMatchesNoUserWhenTheUserHasAnotherPasswordHashThanTheComparedOne(OwnWrite write) {
		UserDocument user = store(false, false);
		UserDocument before = stored(user.id());

		long matched = inTenant(() -> write.write(repository, user.id(), OTHER_HASH));

		assertThat(matched).isZero();
		assertThat(stored(user.id())).isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(OwnWrite.class)
	void writeMatchesNoUserWhenTheUserHasAnLdapLink(OwnWrite write) {
		UserDocument user = store(false, true);
		UserDocument before = stored(user.id());

		long matched = inTenant(() -> write.write(repository, user.id(), HASH));

		assertThat(matched).isZero();
		assertThat(stored(user.id())).isEqualTo(before);
	}

	@Test
	void replaceOwnEmailThrowsDuplicateKeyExceptionAndChangesNothingWhenAnotherUserHasTheEmail() {
		UserDocument user = store(false, false);
		UserDocument other = store(false, false);
		UserDocument before = stored(user.id());

		assertThatExceptionOfType(DuplicateKeyException.class)
			.isThrownBy(() -> inTenant(() -> repository.replaceOwnEmail(user.id(), HASH, other.email())));

		assertThat(stored(user.id())).isEqualTo(before);
	}

	@Test
	void replacePasswordHashIfLocalStillWritesThePasswordHashOfALockedUserWhenAnAdminResetsIt() {
		UserDocument user = store(true, false);

		var before = inTenant(() -> repository.replacePasswordHashIfLocal(user.id(), "{bcrypt}reset"));

		assertThat(before).isPresent();
		UserDocument after = stored(user.id());
		assertThat(after.passwordHash()).isEqualTo("{bcrypt}reset");
		assertThat(after.locked()).isTrue();
	}

	/**
	 * Stores a user with the compared password hash, with a username and a DN that no other case uses. The user is local
	 * unless it gets an LDAP link.
	 */
	private UserDocument store(boolean locked, boolean withLdapLink) {
		String username = "own-" + UUID.randomUUID();
		UserDocument.LdapLink link = withLdapLink
				? new UserDocument.LdapLink("directory-1", "uid=" + username + ",dc=example,dc=com") : null;
		UserDocument user = new UserDocument(null, TenantId.SELF_HOST.value(), username, username + "@example.com", HASH,
				Set.of(Roles.MEMBER), locked, Instant.parse("2026-12-18T09:00:00Z"), List.of(), null, link);
		return inTenant(() -> documents.insert(user));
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
