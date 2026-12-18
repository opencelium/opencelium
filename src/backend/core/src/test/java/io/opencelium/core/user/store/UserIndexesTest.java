package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.data.mongodb.core.query.Criteria.where;

@MongoIntegrationTest
class UserIndexesTest {

	private static final String TENANT = TenantId.SELF_HOST.value();

	private static final String ADMIN = "admin";

	private static final String JDOE_DN = "cn=jdoe,ou=people,dc=example,dc=com";

	private static final String CORP = "corp";

	private static final String PARTNERS = "partners";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserIndexesTest.class, () -> dataDir);
	}

	/** The plain template: the index applies to each write, with or without the tenant limit. */
	@Autowired
	MongoTemplate mongo;

	@BeforeEach
	void removeUsers() {
		mongo.remove(new Query(), UserDocument.class);
	}

	@Test
	void startupCreatesAUniqueIndexOnTenantAndUsername() {
		IndexInfo index = mongo.indexOps(UserDocument.class).getIndexInfo().stream()
				.filter(info -> info.getName().equals(UserIndexes.TENANT_USERNAME)).findFirst().orElseThrow();

		assertThat(index.isUnique()).isTrue();
		assertThat(index.getIndexFields()).extracting(IndexField::getKey).containsExactly("tenantId", "username");
	}

	@Test
	void insertFailsForASecondUserWithTheSameUsernameInOneTenant() {
		mongo.insert(user(TENANT, ADMIN));

		assertThatExceptionOfType(DuplicateKeyException.class).isThrownBy(() -> mongo.insert(user(TENANT, ADMIN)));
	}

	@Test
	void insertAllowsTheSameUsernameInAnotherTenant() {
		mongo.insert(user(TENANT, ADMIN));

		mongo.insert(user("other", ADMIN));

		assertThat(mongo.count(new Query(), UserDocument.class)).isEqualTo(2);
	}

	@Test
	void insertStopsWhenTwoUsersOfOneTenantHaveTheSameEmail() {
		mongo.insert(user(TENANT, "alice", "shared@example.com"));

		assertThatExceptionOfType(DuplicateKeyException.class)
				.isThrownBy(() -> mongo.insert(user(TENANT, "bob", "shared@example.com")));
	}

	@Test
	void insertStoresTwoUsersWithoutAnEmailWhenTheyAreOfOneTenant() {
		// The email is optional: users without one must not collide in the index of the email.
		mongo.insert(user(TENANT, "alice", null));

		mongo.insert(user(TENANT, "bob", null));

		assertThat(mongo.count(new Query(), UserDocument.class)).isEqualTo(2);
	}

	@Test
	void insertStoresTheSameEmailWhenTheUsersAreOfTwoTenants() {
		mongo.insert(user(TENANT, "alice", "shared@example.com"));

		mongo.insert(user("other", "alice", "shared@example.com"));

		assertThat(mongo.count(new Query(), UserDocument.class)).isEqualTo(2);
	}

	@Test
	void startupCreatesAUniqueIndexOnTenantAndTheDirectoryIdAndTheDnOfTheLdapLink() {
		Optional<IndexInfo> found = indexNamed(UserIndexes.TENANT_LDAP_LINK);

		assertThat(found).as("the index %s of the users", UserIndexes.TENANT_LDAP_LINK).isPresent();
		IndexInfo index = found.get();
		assertThat(index.isUnique()).isTrue();
		assertThat(index.getIndexFields()).extracting(IndexField::getKey).containsExactly("tenantId",
				UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DIRECTORY_ID,
				UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DN);
	}

	/**
	 * A database can still have the unique index of the time when an LDAP link held only the DN. That index refuses the
	 * same DN in 2 LDAP directories, so startup removes it.
	 */
	@Test
	void startupRemovesTheUniqueIndexOnTenantAndTheDnAloneWhenTheDatabaseStillHasIt() {
		String dn = UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DN;
		mongo.indexOps(UserDocument.class)
			.createIndex(new Index().on("tenantId", Sort.Direction.ASC).on(dn, Sort.Direction.ASC).unique()
				.named(UserIndexes.TENANT_LDAP_DN).partial(PartialIndexFilter.of(where(dn).exists(true))));

		new UserIndexes(mongo).afterPropertiesSet();

		assertThat(indexNamed(UserIndexes.TENANT_LDAP_DN)).as("the index %s of the users", UserIndexes.TENANT_LDAP_DN)
			.isEmpty();
		assertThat(indexNamed(UserIndexes.TENANT_LDAP_LINK)).as("the index %s of the users", UserIndexes.TENANT_LDAP_LINK)
			.isPresent();
	}

	@Test
	void insertFailsForASecondUserWithTheSameLdapLinkInOneTenant() {
		mongo.insert(ldapUser(TENANT, "jdoe", CORP, JDOE_DN));

		assertThatExceptionOfType(DuplicateKeyException.class)
				.isThrownBy(() -> mongo.insert(ldapUser(TENANT, "john", CORP, JDOE_DN)));
	}

	@Test
	void insertStoresTheSameDnWhenTheLdapLinksAreOfTwoLdapDirectories() {
		mongo.insert(ldapUser(TENANT, "jdoe", CORP, JDOE_DN));

		mongo.insert(ldapUser(TENANT, "jdoe.partner", PARTNERS, JDOE_DN));

		assertThat(mongo.count(new Query(), UserDocument.class)).isEqualTo(2);
	}

	@Test
	void insertStoresTheSameLdapLinkWhenTheUsersAreOfTwoTenants() {
		mongo.insert(ldapUser(TENANT, "jdoe", CORP, JDOE_DN));

		mongo.insert(ldapUser("other", "jdoe", CORP, JDOE_DN));

		assertThat(mongo.count(new Query(), UserDocument.class)).isEqualTo(2);
	}

	/** A user of an LDAP login: no password, and the LDAP link of the directory ID and the DN. */
	private static UserDocument ldapUser(String tenant, String username, String directoryId, String dn) {
		return new UserDocument(null, tenant, username, null, null, Set.of(), false, Instant.now(), List.of(), null,
				new UserDocument.LdapLink(directoryId, dn));
	}

	private Optional<IndexInfo> indexNamed(String name) {
		return mongo.indexOps(UserDocument.class).getIndexInfo().stream()
				.filter(info -> info.getName().equals(name)).findFirst();
	}

	private static UserDocument user(String tenant, String username) {
		return user(tenant, username, null);
	}

	private static UserDocument user(String tenant, String username, String email) {
		Instant now = Instant.now();
		return new UserDocument(null, tenant, username, email, "{bcrypt}x", Set.of(), false, now);
	}

}
