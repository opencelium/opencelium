package io.opencelium.core.auth.ldap;

import java.util.Arrays;
import java.util.stream.Stream;

import com.unboundid.ldap.sdk.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * The syntax check of an LDAP search filter that the rule of the LDAP configuration uses for the group search filter,
 * before any request goes to an LDAP server. It accepts each form that RFC 4515 gives, for example the filters that
 * real LDAP directories need for the groups of a person, and it refuses a text that is not 1 whole filter. The check
 * does not know the attributes of an LDAP directory.
 * <p>
 * The check is stricter than the filter parser of the UnboundID LDAP SDK: it refuses, for example, {@code (&)},
 * {@code (|)} and whitespace around a filter, which that parser can accept. So each text that the check accepts must
 * also be a filter for that parser, and not the opposite.
 */
class LdapFilterSyntaxTest {

	/** A value with the control character NUL, which no filter holds unescaped. */
	private static final String TEXT_WITH_NUL = "(cn=a\0b)";

	@ParameterizedTest(name = "{0}")
	@MethodSource("filtersOfEqualityItemsWithOperators")
	void isFilterIsTrueWhenTheTextIsAFilterOfEqualityItemsWithOperators(String filter) {
		assertThat(LdapFilterSyntax.isFilter(filter)).isTrue();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filtersWithAnExtensibleMatch")
	void isFilterIsTrueWhenTheTextIsAFilterWithAnExtensibleMatch(String filter) {
		assertThat(LdapFilterSyntax.isFilter(filter)).isTrue();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filtersWithOtherItems")
	void isFilterIsTrueWhenTheTextIsAFilterWithOtherItems(String filter) {
		assertThat(LdapFilterSyntax.isFilter(filter)).isTrue();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsThatAreNotExactlyOneFilter")
	void isFilterIsFalseWhenTheTextIsNotExactlyOneFilter(String filter) {
		assertThat(LdapFilterSyntax.isFilter(filter)).isFalse();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithAWrongAttributeOrMatchingRule")
	void isFilterIsFalseWhenTheAttributeOrTheMatchingRuleIsNotValid(String filter) {
		assertThat(LdapFilterSyntax.isFilter(filter)).isFalse();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithAWrongValue")
	void isFilterIsFalseWhenTheValueHasAnUnescapedSpecialCharacterOrAWrongEscape(String filter) {
		assertThat(LdapFilterSyntax.isFilter(filter)).isFalse();
	}

	@Test
	void isFilterIsFalseWhenTheValueHasAControlCharacterNul() {
		assertThat(LdapFilterSyntax.isFilter(TEXT_WITH_NUL)).isFalse();
	}

	/** Only the direction "accepted by the check" is compared: the check refuses some texts that the SDK accepts. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("allSamples")
	void isFilterIsTrueOnlyForATextThatTheLdapSdkAlsoParsesAsAFilter(String text) {
		if (LdapFilterSyntax.isFilter(text)) {
			assertThatCode(() -> Filter.create(text)).as("the parse of the UnboundID LDAP SDK").doesNotThrowAnyException();
		}
	}

	static String[] filtersOfEqualityItemsWithOperators() {
		return new String[] { "(member={0})", "(uniqueMember={0})", "(memberUid=jdoe)", "(member=)",
				"(&(objectClass=groupOfNames)(member={0}))", "(|(member={0})(uniqueMember={0}))",
				"(&(objectClass=group)(!(cn=disabled*))(|(member={0})(managedBy={0})))" };
	}

	static String[] filtersWithAnExtensibleMatch() {
		return new String[] { "(member:1.2.840.113556.1.4.1941:={0})", "(cn:dn:=admins)", "(:caseExactMatch:=admins)",
				"(cn:dn:2.5.13.5:=admins)", "(:1.2.840.113556.1.4.1941:={0})" };
	}

	static String[] filtersWithOtherItems() {
		return new String[] { "(cn=*)", "(cn=adm*)", "(cn=*min*s)", "(cn>=a)", "(cn<=z)", "(cn~=admin)",
				"(cn;lang-de=x)", "(2.5.4.3=admins)", "(cn=a\\28b\\29)", "(cn=\\5c)" };
	}

	static String[] textsThatAreNotExactlyOneFilter() {
		return new String[] { "", "member={0}", "(member={0}", "((member={0})", "(member={0}))", "()", "(&)", "(|)",
				"(!)", "(&(cn=a)", "(!(cn=a)(cn=b))", "(cn=a)(cn=b)", "(cn=a) ", " (cn=a)" };
	}

	static String[] textsWithAWrongAttributeOrMatchingRule() {
		return new String[] { "(=x)", "(cn)", "(1abc=x)", "(-cn=x)", "(cn;=x)", "(:=x)", "(cn:dn=x)", "(cn:a:b:=x)",
				"(1.=x)", "(1..2=x)", "(cn!=x)" };
	}

	static String[] textsWithAWrongValue() {
		return new String[] { "(cn=a(b)", "(cn=a)b)", "(cn=\\zz)", "(cn=\\4)", "(cn=\\)", "(cn=a\\", "(cn>=a*)",
				"(cn~=a*)", "(cn<=*)" };
	}

	/** Each text of the cases of this class, those that the check accepts and those that it refuses. */
	static Stream<String> allSamples() {
		return Stream.of(filtersOfEqualityItemsWithOperators(), filtersWithAnExtensibleMatch(), filtersWithOtherItems(),
				textsThatAreNotExactlyOneFilter(), textsWithAWrongAttributeOrMatchingRule(), textsWithAWrongValue(),
				new String[] { TEXT_WITH_NUL })
			.flatMap(Arrays::stream);
	}

}
