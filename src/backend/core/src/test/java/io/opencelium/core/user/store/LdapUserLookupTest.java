package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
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
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.EmailTakenException;
import io.opencelium.core.user.LdapIdentity;
import io.opencelium.core.user.LdapUser;
import io.opencelium.core.user.LdapUserService;
import io.opencelium.core.user.UserLockedException;
import io.opencelium.core.user.UsernameTakenException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * After a correct LDAP login core finds the OpenCelium user of the LDAP account in the current tenant: the OpenCelium
 * user with the LDAP link of the directory ID and the DN of the LDAP account. Else core makes a new OpenCelium user
 * with that LDAP link, with the role {@code MEMBER}, without a password and not locked. It gets its username from the
 * username attribute and its email from the email attribute of the LDAP account, the email in lower case. A DN that
 * differs only in upper case and lower case and in the spaces around {@code ,} and {@code =} is the same DN. The same
 * DN with another directory ID is the LDAP account of another LDAP directory. An LDAP account without an email gives an
 * OpenCelium user without an email. A later LDAP login does not change the username or the email of the OpenCelium
 * user. The lookup gives the OpenCelium user as the login starts its session; the cases read the other fields in the
 * stored user document, and find a user through a second lookup and the number of users, not through the stored text
 * of the DN.
 * <p>
 * The lookup refuses a locked OpenCelium user with the LDAP link with {@link UserLockedException}. It refuses to make a
 * new OpenCelium user whose username belongs to another OpenCelium user with {@link UsernameTakenException}, and one
 * whose email belongs to another OpenCelium user, compared without a difference between upper case and lower case,
 * with {@link EmailTakenException}. A refusal makes no user and changes no user.
 */
@MongoIntegrationTest
class LdapUserLookupTest {

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String JDOE_DN = "cn=jdoe,ou=people,dc=example,dc=com";

	/** The directory ID of the LDAP configuration of most cases. */
	private static final String CORP = "corp";

	/** The directory ID of a second LDAP configuration, whose LDAP directory can hold the same DN. */
	private static final String PARTNERS = "partners";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapUserLookupTest.class, () -> dataDir);
	}

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	LdapUserService ldapUsers;

	/** Each case starts with the default admin as the only OpenCelium user. */
	@BeforeEach
	void removeTheUsersOtherThanTheDefaultAdmin() {
		mongo.remove(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	@Test
	void findOrCreateByLdapLinkMakesAnOpenCeliumUserWithTheLdapLinkTheMemberRoleAndNoPasswordWhenNoUserHasTheLink() {
		LdapUser user = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "JDoe@Example.COM"));

		assertThat(user.id()).as("the ID of the stored OpenCelium user").isNotBlank();
		assertThat(user.tenantId()).isEqualTo(TenantId.SELF_HOST);
		assertThat(user.username()).isEqualTo("jdoe");
		assertThat(user.roles()).as("the roles of the new OpenCelium user").containsExactly(Roles.MEMBER);
		UserDocument stored = storedUser(user.id());
		assertThat(stored.tenantId()).isEqualTo(TenantId.SELF_HOST.value());
		assertThat(stored.username()).isEqualTo("jdoe");
		assertThat(stored.email()).isEqualTo("jdoe@example.com");
		assertThat(stored.roles()).as("the stored roles").containsExactly(Roles.MEMBER);
		assertThat(stored.passwordHash()).as("the stored password hash").isNull();
		assertThat(stored.locked()).as("the stored lock").isFalse();
		assertThat(stored.ldapLink()).as("the stored LDAP link").isNotNull();
		assertThat(stored.ldapLink().directoryId()).as("the directory ID of the stored LDAP link").isEqualTo(CORP);
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkMakesAnOpenCeliumUserWithoutAnEmailWhenTheLdapAccountHasNoEmail() {
		LdapUser user = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", null));

		UserDocument stored = storedUser(user.id());
		assertThat(stored.username()).isEqualTo("jdoe");
		assertThat(stored.email()).as("the stored email").isNull();
		assertThat(stored.ldapLink()).as("the stored LDAP link").isNotNull();
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkGivesTheOpenCeliumUserOfTheLinkWithoutANewUserWhenTheLinkExists() {
		LdapUser first = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser second = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com"));

		assertThat(second.id()).as("the OpenCelium user of the second lookup").isEqualTo(first.id());
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkGivesTheUserOfTheLinkWhenTheDnDiffersOnlyInCaseAndInTheSpacesAroundTheSeparators() {
		LdapUser first = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser second = findOrCreate(
				new LdapIdentity(CORP, "CN = JDoe , OU=People,DC = Example, dc=COM", "jdoe", "jdoe@example.com"));

		assertThat(second.id()).as("the OpenCelium user of the second lookup").isEqualTo(first.id());
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkKeepsTheUsernameAndTheEmailWhenTheLdapAccountHasOtherValuesAtALaterLogin() {
		LdapUser first = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser second = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "john.doe", "john.doe@example.com"));

		assertThat(second.id()).as("the OpenCelium user of the second lookup").isEqualTo(first.id());
		assertThat(second.username()).isEqualTo("jdoe");
		UserDocument stored = storedUser(first.id());
		assertThat(stored.username()).isEqualTo("jdoe");
		assertThat(stored.email()).isEqualTo("jdoe@example.com");
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkMakesAnotherOpenCeliumUserWhenTheDnIsOfAnotherLdapAccount() {
		LdapUser jdoe = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser asmith = findOrCreate(
				new LdapIdentity(CORP, "cn=asmith,ou=people,dc=example,dc=com", "asmith", "asmith@example.com"));

		assertThat(asmith.id()).as("the OpenCelium user of the other LDAP account").isNotEqualTo(jdoe.id());
		assertThat(asmith.username()).isEqualTo("asmith");
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isEqualTo(2);
	}

	/**
	 * 2 LDAP directories can hold the same DN for 2 different persons. The LDAP link holds the directory ID with the DN,
	 * so the account of the second LDAP directory gets a user of its own.
	 */
	@Test
	void findOrCreateByLdapLinkMakesAnotherOpenCeliumUserWhenTheDnIsTheSameAndTheDirectoryIdIsAnother() {
		LdapUser corpUser = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser partnerUser = findOrCreate(new LdapIdentity(PARTNERS, JDOE_DN, "jdoe.partner", "jdoe@partner.com"));

		assertThat(partnerUser.id()).as("the OpenCelium user of the second LDAP directory").isNotEqualTo(corpUser.id());
		assertThat(partnerUser.username()).isEqualTo("jdoe.partner");
		UserDocument.LdapLink link = storedUser(partnerUser.id()).ldapLink();
		assertThat(link.directoryId()).as("the directory ID of the stored LDAP link").isEqualTo(PARTNERS);
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isEqualTo(2);
	}

	/**
	 * The person of the second LDAP directory has the same DN and the same username as the OpenCelium user of the
	 * first one. The lookup must not give that user: it refuses to make a second user with the username.
	 */
	@Test
	void findOrCreateByLdapLinkThrowsUsernameTakenExceptionAndGivesNotTheUserOfTheSameDnOfAnotherDirectory() {
		LdapUser corpUser = findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com"));
		UserDocument stored = storedUser(corpUser.id());

		assertThatExceptionOfType(UsernameTakenException.class)
			.isThrownBy(() -> findOrCreate(new LdapIdentity(PARTNERS, JDOE_DN, "jdoe", "jdoe@partner.com")));

		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(stored);
	}

	@Test
	void findOrCreateByLdapLinkThrowsUserLockedExceptionAndChangesNoUserWhenTheUserOfTheLinkIsLocked() {
		LdapIdentity jdoe = new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com");
		LdapUser user = findOrCreate(jdoe);
		mongo.updateFirst(new Query(where("username").is("jdoe")), new Update().set("locked", true),
				UserDocument.class);
		UserDocument locked = storedUser(user.id());

		assertThatExceptionOfType(UserLockedException.class).isThrownBy(() -> findOrCreate(jdoe));

		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(locked);
	}

	@Test
	void findOrCreateByLdapLinkThrowsUsernameTakenExceptionAndMakesNoUserWhenAnotherUserHasTheUsername() {
		UserDocument local = storedUser(UserFixture.aUser("jdoe", newPassword())
			.withEmail("john@example.com")
			.storeIn(tenantRunner, documents)
			.id());

		assertThatExceptionOfType(UsernameTakenException.class)
			.isThrownBy(() -> findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@example.com")));

		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(local);
	}

	/**
	 * A login looks up a name as a username before it looks it up as an email, so a new user whose username is the
	 * email of another user would take the login of that user by email.
	 */
	@Test
	void findOrCreateByLdapLinkThrowsUsernameTakenExceptionAndMakesNoUserWhenTheUsernameIsTheEmailOfAnotherUser() {
		UserDocument jane = storedUser(UserFixture.aUser("jane", newPassword())
			.withEmail("jane@example.com")
			.storeIn(tenantRunner, documents)
			.id());

		assertThatExceptionOfType(UsernameTakenException.class)
			.isThrownBy(() -> findOrCreate(new LdapIdentity(CORP, JDOE_DN, "Jane@Example.com", "jdoe@example.com")));

		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(jane);
	}

	@Test
	void findOrCreateByLdapLinkThrowsEmailTakenExceptionAndMakesNoUserWhenAnotherUserHasTheEmailInOtherLetterCase() {
		UserDocument jane = storedUser(UserFixture.aUser("jane", newPassword())
			.withEmail("JDoe@Example.com")
			.storeIn(tenantRunner, documents)
			.id());

		assertThatExceptionOfType(EmailTakenException.class)
			.isThrownBy(() -> findOrCreate(new LdapIdentity(CORP, JDOE_DN, "jdoe", "jdoe@EXAMPLE.COM")));

		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(jane);
	}

	/** The lookup in the self-host tenant, as an LDAP login runs it. */
	private LdapUser findOrCreate(LdapIdentity identity) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> ldapUsers.findOrCreateByLdapLink(identity));
	}

	/** The stored user document of the ID; the assertion fails when the users collection has none. */
	private UserDocument storedUser(String id) {
		UserDocument stored = mongo.findById(id, UserDocument.class);
		assertThat(stored).as("the stored OpenCelium user").isNotNull();
		return stored;
	}

	private long newUserCount() {
		return mongo.count(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	/** The stored user documents other than the default admin. */
	private List<UserDocument> newUsers() {
		return mongo.find(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

}
