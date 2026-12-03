package io.opencelium.core.user;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * After a correct LDAP login core finds the OpenCelium user of the LDAP account in the current tenant: the OpenCelium
 * user with the LDAP link of the DN of the LDAP account. Else core makes a new OpenCelium user with that LDAP link,
 * without a role, without a password and not locked. It gets its username from the username attribute and its email
 * from the email attribute of the LDAP account, the email in lower case. A DN that differs only in upper case and lower
 * case and in the spaces around {@code ,} and {@code =} is the same DN. An LDAP account without an email gives an
 * OpenCelium user without an email. A later LDAP login does not change the username or the email of the OpenCelium
 * user. The lookup gives the OpenCelium user as the login starts its session; the cases read the other fields in the
 * stored user document, and find a user through a second lookup and the number of users, not through the stored text
 * of the DN.
 */
@MongoIntegrationTest
class LdapUserLookupTest {

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String JDOE_DN = "cn=jdoe,ou=people,dc=example,dc=com";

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
	LdapUserService ldapUsers;

	/** Each case starts with the default admin as the only OpenCelium user. */
	@BeforeEach
	void removeTheUsersOtherThanTheDefaultAdmin() {
		mongo.remove(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	@Test
	void findOrCreateByLdapLinkMakesAnOpenCeliumUserWithTheLdapLinkWithoutARoleOrAPasswordWhenNoUserHasTheLink() {
		LdapUser user = findOrCreate(new LdapIdentity(JDOE_DN, "jdoe", "JDoe@Example.COM"));

		assertThat(user.id()).as("the ID of the stored OpenCelium user").isNotBlank();
		assertThat(user.tenantId()).isEqualTo(TenantId.SELF_HOST);
		assertThat(user.username()).isEqualTo("jdoe");
		assertThat(user.roles()).as("the roles of the new OpenCelium user").isEmpty();
		UserDocument stored = storedUser(user.id());
		assertThat(stored.tenantId()).isEqualTo(TenantId.SELF_HOST.value());
		assertThat(stored.username()).isEqualTo("jdoe");
		assertThat(stored.email()).isEqualTo("jdoe@example.com");
		assertThat(stored.roles()).as("the stored roles").isEmpty();
		assertThat(stored.passwordHash()).as("the stored password hash").isNull();
		assertThat(stored.locked()).as("the stored lock").isFalse();
		assertThat(stored.ldapLink()).as("the stored LDAP link").isNotNull();
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkMakesAnOpenCeliumUserWithoutAnEmailWhenTheLdapAccountHasNoEmail() {
		LdapUser user = findOrCreate(new LdapIdentity(JDOE_DN, "jdoe", null));

		UserDocument stored = storedUser(user.id());
		assertThat(stored.username()).isEqualTo("jdoe");
		assertThat(stored.email()).as("the stored email").isNull();
		assertThat(stored.ldapLink()).as("the stored LDAP link").isNotNull();
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkGivesTheOpenCeliumUserOfTheLinkWithoutANewUserWhenTheLinkExists() {
		LdapUser first = findOrCreate(new LdapIdentity(JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser second = findOrCreate(new LdapIdentity(JDOE_DN, "jdoe", "jdoe@example.com"));

		assertThat(second.id()).as("the OpenCelium user of the second lookup").isEqualTo(first.id());
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkGivesTheUserOfTheLinkWhenTheDnDiffersOnlyInCaseAndInTheSpacesAroundTheSeparators() {
		LdapUser first = findOrCreate(new LdapIdentity(JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser second = findOrCreate(
				new LdapIdentity("CN = JDoe , OU=People,DC = Example, dc=COM", "jdoe", "jdoe@example.com"));

		assertThat(second.id()).as("the OpenCelium user of the second lookup").isEqualTo(first.id());
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkKeepsTheUsernameAndTheEmailWhenTheLdapAccountHasOtherValuesAtALaterLogin() {
		LdapUser first = findOrCreate(new LdapIdentity(JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser second = findOrCreate(new LdapIdentity(JDOE_DN, "john.doe", "john.doe@example.com"));

		assertThat(second.id()).as("the OpenCelium user of the second lookup").isEqualTo(first.id());
		assertThat(second.username()).isEqualTo("jdoe");
		UserDocument stored = storedUser(first.id());
		assertThat(stored.username()).isEqualTo("jdoe");
		assertThat(stored.email()).isEqualTo("jdoe@example.com");
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isOne();
	}

	@Test
	void findOrCreateByLdapLinkMakesAnotherOpenCeliumUserWhenTheDnIsOfAnotherLdapAccount() {
		LdapUser jdoe = findOrCreate(new LdapIdentity(JDOE_DN, "jdoe", "jdoe@example.com"));

		LdapUser asmith = findOrCreate(
				new LdapIdentity("cn=asmith,ou=people,dc=example,dc=com", "asmith", "asmith@example.com"));

		assertThat(asmith.id()).as("the OpenCelium user of the other LDAP account").isNotEqualTo(jdoe.id());
		assertThat(asmith.username()).isEqualTo("asmith");
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isEqualTo(2);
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

}
