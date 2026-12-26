package io.opencelium.core.variables.shared;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.testsupport.GlobalVariableRequests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the addresses of a secret global variable: 1 to 20 texts, each with the scheme {@code http} or
 * {@code https} and a host of 253 characters or less. The text of an address is {@code scheme://host:port}, with the
 * scheme and the host in lower case and always with the port: without a port in the body, the default port of the
 * scheme applies. A text with another part, for example a path or a user part, is no address, because core does not
 * remove a part silently. The same address 2 times, also in 2 forms, is 1 address at its first place, but each text
 * counts for the limit of 20. A value that breaks a rule gives 1 error with the name of the field and the rule that it
 * breaks, also when more than 1 address is incorrect.
 */
class AddressRulesTest {

	private final List<FieldError> errors = new ArrayList<>();

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctAddresses")
	void addressesGivesTheSchemeTheHostAndThePortWhenTheTextIsAnAddress(String text, String address) {
		assertThat(AddressRules.addresses(List.of(text), errors)).containsExactly(address);
		assertThat(errors).isEmpty();
	}

	static Stream<Arguments> correctAddresses() {
		return Stream.of(arguments("https://chat.example.com", "https://chat.example.com:443"),
				arguments("http://chat.example.com", "http://chat.example.com:80"),
				arguments("https://chat.example.com:443", "https://chat.example.com:443"),
				arguments("https://chat.example.com:8443", "https://chat.example.com:8443"),
				arguments("http://chat.example.com:443", "http://chat.example.com:443"),
				arguments("https://chat.example.com:65535", "https://chat.example.com:65535"),
				arguments("HTTPS://Chat.Example.COM", "https://chat.example.com:443"),
				arguments("http://localhost:8080", "http://localhost:8080"),
				arguments("https://192.0.2.10", "https://192.0.2.10:443"),
				arguments("http://[2001:DB8::1]:8080", "http://[2001:db8::1]:8080"));
	}

	/** Only the characters of the host count: the scheme and the port come on top of the limit. */
	@Test
	void addressesGivesTheAddressWhenTheHostHas253Characters() {
		String address = "https://" + GlobalVariableRequests.aHost(253) + ":65535";

		assertThat(AddressRules.addresses(List.of(address), errors)).containsExactly(address);
		assertThat(errors).isEmpty();
	}

	@Test
	void addressesGivesOutsideLimitsWhenTheHostOfOneAddressHas254Characters() {
		List<String> texts = List.of("https://chat.example.com", "https://" + GlobalVariableRequests.aHost(254));

		assertThat(AddressRules.addresses(texts, errors)).isNull();
		assertThat(errors).containsExactly(new FieldError("addresses", FieldProblem.OUTSIDE_LIMITS));
	}

	@Test
	void addressesGivesEachAddressInTheOrderOfTheValueWhenItHas20Addresses() {
		List<String> texts = hosts(20);

		List<String> addresses = AddressRules.addresses(texts, errors);

		assertThat(addresses).hasSize(20)
			.startsWith("https://chat-1.example.com:443", "https://chat-2.example.com:443")
			.endsWith("https://chat-20.example.com:443");
		assertThat(errors).isEmpty();
	}

	@Test
	void addressesGivesAnAddressOneTimeAtItsFirstPlaceWhenTheValueHasItInMoreThanOneForm() {
		List<String> texts = List.of("https://chat.example.com", "https://files.example.com",
				"https://chat.example.com:443", "HTTPS://Files.Example.com", "https://chat.example.com",
				"http://chat.example.com");

		assertThat(AddressRules.addresses(texts, errors)).containsExactly("https://chat.example.com:443",
				"https://files.example.com:443", "http://chat.example.com:80");
		assertThat(errors).isEmpty();
	}

	/** The 21 texts are only 20 different addresses. */
	@Test
	void addressesGivesOutsideLimitsWhen21TextsHaveAnAddressTwoTimes() {
		List<String> texts = new ArrayList<>(hosts(20));
		texts.add("https://chat-1.example.com:443");

		assertThat(AddressRules.addresses(texts, errors)).isNull();
		assertThat(errors).containsExactly(new FieldError("addresses", FieldProblem.OUTSIDE_LIMITS));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectAddresses")
	void addressesNamesTheFieldAndTheProblemOneTimeWhenTheValueBreaksARule(String form, Object value,
			FieldProblem problem) {
		assertThat(AddressRules.addresses(value, errors)).isNull();
		assertThat(errors).containsExactly(new FieldError("addresses", problem));
	}

	static Stream<Arguments> incorrectAddresses() {
		return Stream.of(arguments("null", null, FieldProblem.MISSING_FIELD),
				arguments("a text", "https://chat.example.com", FieldProblem.WRONG_TYPE),
				arguments("an object", Map.of("0", "https://chat.example.com"), FieldProblem.WRONG_TYPE),
				arguments("a boolean", true, FieldProblem.WRONG_TYPE),
				arguments("a number after an address", List.of("https://chat.example.com", 42),
						FieldProblem.WRONG_TYPE),
				arguments("null after an address", Arrays.asList("https://chat.example.com", null),
						FieldProblem.WRONG_TYPE),
				arguments("a list in the list", List.of(List.of("https://chat.example.com")), FieldProblem.WRONG_TYPE),
				arguments("an empty list", List.of(), FieldProblem.OUTSIDE_LIMITS),
				arguments("21 addresses", hosts(21), FieldProblem.OUTSIDE_LIMITS));
	}

	/**
	 * Each text has no scheme {@code http} or {@code https}, no host or no correct port, or it has a part that is not
	 * the scheme, the host or the port. A part can be empty, for example the query after a question mark at the end.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithoutAnAddress")
	void addressesGivesWrongFormWhenATextIsNoAddress(String form, String text) {
		assertThat(AddressRules.addresses(List.of(text), errors)).isNull();
		assertThat(errors).containsExactly(new FieldError("addresses", FieldProblem.WRONG_FORM));
	}

	static Stream<Arguments> textsWithoutAnAddress() {
		return Stream.of(arguments("an empty text", ""), arguments("a host", "chat.example.com"),
				arguments("a host and a port", "chat.example.com:443"),
				arguments("a host after 2 slashes", "//chat.example.com"),
				arguments("the scheme ftp", "ftp://chat.example.com"),
				arguments("the scheme ws", "ws://chat.example.com"), arguments("a scheme without a host", "https://"),
				arguments("a port without a host", "https://:443"),
				arguments("the port 0", "https://chat.example.com:0"),
				arguments("the port 65536", "https://chat.example.com:65536"),
				arguments("a port that is no number", "https://chat.example.com:https"),
				arguments("a backslash before the port", "https://chat.example.com\\:8443"),
				arguments("a space in the host", "https://chat example.com"),
				arguments("a placeholder as the host", "https://{host}"),
				arguments("a placeholder as the port", "https://chat.example.com:{port}"),
				arguments("a reference as the address", "{#global.chatBaseUrl}"),
				arguments("a reference in the host", "https://{#global.team}.example.com"),
				arguments("a path", "https://chat.example.com/hooks"),
				arguments("a slash at the end", "https://chat.example.com/"),
				arguments("a slash after the port", "https://chat.example.com:443/"),
				arguments("a query", "https://chat.example.com?team=1"),
				arguments("an empty query", "https://chat.example.com?"),
				arguments("a fragment", "https://chat.example.com#team"),
				arguments("an empty fragment", "https://chat.example.com#"),
				arguments("a user part", "https://team@chat.example.com"),
				arguments("an empty user part", "https://@chat.example.com"),
				arguments("a host as the user part", "https://chat.example.com@files.example.com"));
	}

	/** A correct address does not hide an incorrect one, and 2 incorrect addresses are 1 field that breaks a rule. */
	@Test
	void addressesGivesOneErrorWhenTwoOfThreeTextsAreNoAddress() {
		List<String> texts = List.of("https://chat.example.com", "chat.example.com", "ftp://chat.example.com");

		assertThat(AddressRules.addresses(texts, errors)).isNull();
		assertThat(errors).containsExactly(new FieldError("addresses", FieldProblem.WRONG_FORM));
	}

	/** The response names each field that breaks a rule, so the rule must not remove the error of an earlier field. */
	@Test
	void addressesKeepsTheErrorOfAnEarlierFieldWhenTheValueBreaksARule() {
		errors.add(new FieldError("name", FieldProblem.WRONG_FORM));

		AddressRules.addresses(Collections.emptyList(), errors);

		assertThat(errors).containsExactly(new FieldError("name", FieldProblem.WRONG_FORM),
				new FieldError("addresses", FieldProblem.OUTSIDE_LIMITS));
	}

	/** @return a list of so many different addresses: https://chat-1.example.com, https://chat-2.example.com, ... */
	private static List<String> hosts(int count) {
		return IntStream.rangeClosed(1, count).mapToObj(number -> "https://chat-" + number + ".example.com").toList();
	}

}
