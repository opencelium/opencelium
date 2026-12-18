package io.opencelium.core.auth.ldap;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2 DNs are the same group when they name the same entry: upper case and lower case, the whitespace around a comma,
 * the form of an escaped character and the order of the values of a multi-valued RDN make no difference. An escaped
 * comma is part of a value and never separates 2 RDNs. A DN of another entry, also of the parent entry, is another
 * group. A text that is not a DN is the same group as no text, and the comparison throws no exception for it.
 */
class GroupDnsTest {

	private static final String ADMINS = "cn=admins,ou=groups,dc=example,dc=com";

	@Test
	void sameGroupIsTrueWhenTheDnsDifferInLetterCase() {
		assertThat(GroupDns.sameGroup("CN=Admins,OU=Groups,DC=Example,DC=COM", ADMINS)).isTrue();
	}

	@Test
	void sameGroupIsTrueWhenTheDnsDifferInTheWhitespaceAroundAComma() {
		assertThat(GroupDns.sameGroup("cn=admins , ou=groups,  dc=example ,dc=com", ADMINS)).isTrue();
	}

	@Test
	void sameGroupIsTrueWhenTheDnsDifferInTheOrderOfTheValuesOfAMultiValuedRdn() {
		assertThat(GroupDns.sameGroup("cn=x+uid=y,ou=groups,dc=example,dc=com", "uid=y+cn=x,ou=groups,dc=example,dc=com"))
			.isTrue();
	}

	@Test
	void sameGroupIsTrueWhenTheDnsDifferInTheFormOfAnEscapedComma() {
		assertThat(GroupDns.sameGroup("cn=a\\,b,ou=groups,dc=example,dc=com", "cn=a\\2cb,ou=groups,dc=example,dc=com"))
			.isTrue();
	}

	@Test
	void sameGroupIsFalseWhenAnEscapedCommaIsPartOfTheValueInOneDnAndASeparatorInTheOther() {
		assertThat(GroupDns.sameGroup("cn=a\\,b,ou=groups,dc=example,dc=com", "cn=a,cn=b,ou=groups,dc=example,dc=com"))
			.isFalse();
		assertThat(GroupDns.sameGroup("cn=a\\,cn=b,ou=groups,dc=example,dc=com",
				"cn=a,cn=b,ou=groups,dc=example,dc=com"))
			.isFalse();
	}

	@Test
	void sameGroupIsFalseWhenTheDnsNameAnotherEntry() {
		assertThat(GroupDns.sameGroup("cn=staff,ou=groups,dc=example,dc=com", ADMINS)).as("another group").isFalse();
		assertThat(GroupDns.sameGroup("ou=groups,dc=example,dc=com", ADMINS)).as("the parent entry").isFalse();
		assertThat(GroupDns.sameGroup("cn=admins,ou=people,dc=example,dc=com", ADMINS)).as("another parent entry")
			.isFalse();
	}

	@Test
	void sameGroupIsFalseWithoutAnExceptionWhenATextIsNotADn() {
		for (String text : new String[] { "admins", "cn=admins,ou", "cn=admins,,dc=com", "=admins,dc=com" }) {
			assertThat(GroupDns.sameGroup(text, ADMINS)).as("the found group %s", text).isFalse();
			assertThat(GroupDns.sameGroup(ADMINS, text)).as("the mapped group %s", text).isFalse();
			assertThat(GroupDns.sameGroup(text, text)).as("the text %s twice", text).isFalse();
		}
	}

}
