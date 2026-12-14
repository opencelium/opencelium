package io.opencelium.core.user;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The text of an LDAP identity shows no DN and no email: they name a person, and a log line can hold the text. */
class LdapIdentityTest {

	@Test
	void toStringShowsNoDnAndNoEmailOfTheLdapIdentity() {
		String dn = "cn=Jane Doe,ou=people,dc=example,dc=com";
		String email = "jane.doe@example.com";

		String text = new LdapIdentity("corp", dn, "jdoe", email).toString();

		assertThat(text).as("the text of the LDAP identity")
			.doesNotContain(dn)
			.doesNotContain("Jane Doe")
			.doesNotContain(email)
			.doesNotContain("@");
	}

}
