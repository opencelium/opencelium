package io.opencelium.core.auth.ldap;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2 DNs are the same group when they name the same entry: upper case and lower case, the whitespace around a comma,
 * the form of an escaped character and the order of the values of a multi-valued RDN make no difference. Upper case
 * and lower case are those of the ASCII letters only: each other character of an attribute type or of a value must be
 * equal, so that a group with a lookalike letter, for example the dotless i (U+0131) or the Kelvin sign (U+212A), is
 * never a mapped group. A non-ASCII letter that is equal in both DNs is no difference. An escaped
 * comma is part of a value and never separates 2 RDNs. A DN of another entry, also of the parent entry, is another
 * group. A text that is not a DN is the same group as no text, and the comparison throws no exception for it. This
 * also holds for a text with a backslash that is not followed by a special character or 2 hexadecimal digits, and for
 * a value with {@code #} that is not followed by hexadecimal digits.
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

	/**
	 * The dotless i and the Kelvin sign become an ASCII letter in a case conversion of Java, but an LDAP server keeps
	 * them apart from that letter.
	 */
	@Test
	void sameGroupIsFalseWhenTheDnsDifferOnlyInANonAsciiLetterThatFoldsToAnAsciiLetter() {
		String dotlessI = "cn=adm\u0131ns,ou=groups,dc=example,dc=com";
		String kelvinSign = "cn=\u212Aeys,ou=groups,dc=example,dc=com";
		String keys = "cn=keys,ou=groups,dc=example,dc=com";
		String dotlessIInTheType = "u\u0131d=admins,ou=groups,dc=example,dc=com";

		assertThat(GroupDns.sameGroup(dotlessI, ADMINS)).as("the dotless i in the found group").isFalse();
		assertThat(GroupDns.sameGroup(ADMINS, dotlessI)).as("the dotless i in the mapped group").isFalse();
		assertThat(GroupDns.sameGroup(kelvinSign, keys)).as("the Kelvin sign in the found group").isFalse();
		assertThat(GroupDns.sameGroup(keys, kelvinSign)).as("the Kelvin sign in the mapped group").isFalse();
		assertThat(GroupDns.sameGroup(dotlessIInTheType, "uid=admins,ou=groups,dc=example,dc=com"))
			.as("the dotless i in the attribute type")
			.isFalse();
	}

	@Test
	void sameGroupIsTrueWhenTheDnsHaveTheSameNonAsciiLettersAndDifferOnlyInAsciiLetterCase() {
		assertThat(GroupDns.sameGroup("CN=M\u00fcller-Team, OU=Groups,DC=example,DC=com",
				"cn=m\u00fcller-team,ou=groups,dc=example,dc=com"))
			.isTrue();
	}

	@Test
	void isDnAndSameGroupAreFalseWithoutAnExceptionWhenTheTextHasABadEscapeOrABadHexValue() {
		for (String text : new String[] { "cn=a\\zz,ou=groups,dc=example,dc=com", "cn=#zz,ou=groups,dc=example,dc=com",
				"cn=a\\", "cn=a\\2,ou=groups,dc=example,dc=com" }) {
			assertThat(GroupDns.isDn(text)).as("the form of %s", text).isFalse();
			assertThat(GroupDns.sameGroup(text, ADMINS)).as("the found group %s", text).isFalse();
			assertThat(GroupDns.sameGroup(ADMINS, text)).as("the mapped group %s", text).isFalse();
			assertThat(GroupDns.sameGroup(text, text)).as("the text %s twice", text).isFalse();
		}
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
