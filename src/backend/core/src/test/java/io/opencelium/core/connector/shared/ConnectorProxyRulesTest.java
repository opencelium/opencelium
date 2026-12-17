package io.opencelium.core.connector.shared;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.proxy.ProxyMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the field {@code proxy} of a connector, as the make and the change of the values give it: a JSON object
 * with {@code mode}, which is {@code inherit}, {@code own} or {@code none}. A make without the field, or with a JSON
 * {@code null}, gets {@code inherit}. {@code own} must have the proxy URL: 255 characters or less, only the scheme
 * {@code http}, a host name or an IP address, and a port from 1 to 65535 that it can leave out. The proxy username is
 * optional, with 1 to 255 characters and no control character. The proxy password is optional, only with the proxy
 * username, with 1 to 255 characters, and not the mask {@code ****}. {@code inherit} and {@code none} have no other
 * field. Each field that breaks a rule gives 1 field error with the name {@code proxy.<field>}, and the rules then
 * give no connector proxy.
 * <p>
 * A change gives the full connector proxy. A change without a proxy password keeps the kept proxy password when it has
 * the same proxy URL. With a new proxy URL and a proxy username, it must give the proxy password again, also from the
 * owner: else {@code proxy.password} is a missing field. A change without a proxy username, and a change to
 * {@code inherit} or {@code none}, keep no proxy password.
 * <p>
 * A change sends the requests of the connector through another proxy when it changes the mode to {@code inherit} or to
 * {@code own}, or gives another proxy URL of {@code own}, compared exactly. A new proxy username or proxy password at
 * the same proxy URL sends them through the same proxy. A change to {@code none} gives no new proxy a request.
 * <p>
 * The text of the stored connector proxy and of an accepted change shows no proxy URL, no proxy username and no proxy
 * password, because a log line can show the text of a record.
 */
class ConnectorProxyRulesTest {

	private static final String URL = "http://proxy.acme.com:3128";

	private static final String NEW_URL = "http://proxy2.acme.com:3128";

	private static final String USERNAME = "oc-proxy";

	private static final String NEW_USERNAME = "oc-proxy-2";

	private static final String MASK = "****";

	private static final ConnectorProxy STORED_INHERIT = new ConnectorProxy(ProxyMode.INHERIT, null, null, false);

	private static final ConnectorProxy STORED_NONE = new ConnectorProxy(ProxyMode.NONE, null, null, false);

	private static final ConnectorProxy STORED_OWN_WITH_PASSWORD = new ConnectorProxy(ProxyMode.OWN, URL, USERNAME,
			true);

	private final List<FieldError> errors = new ArrayList<>();

	private final String password = newPassword();

	@Test
	void forMakeGivesInheritWhenTheBodyHasNoProxy() {
		ProxyChange made = ConnectorProxyRules.forMake(null, errors);

		assertChange(made, ProxyMode.INHERIT, null, null, null, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "inherit", "none" })
	void forMakeGivesTheModeWithoutAProxyWhenTheModeIsInheritOrNone(String mode) {
		ProxyChange made = ConnectorProxyRules.forMake(proxy(mode, null, null, null), errors);

		assertChange(made, modeOf(mode), null, null, null, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@Test
	void forMakeGivesTheOwnProxyWithTheProxyUsernameAndTheNewProxyPasswordWhenTheBodyGivesThem() {
		ProxyChange made = ConnectorProxyRules.forMake(proxy("own", URL, USERNAME, password), errors);

		assertChange(made, ProxyMode.OWN, URL, USERNAME, password, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@Test
	void forMakeGivesTheOwnProxyWithoutAProxyUsernameWhenTheBodyGivesOnlyTheProxyUrl() {
		ProxyChange made = ConnectorProxyRules.forMake(proxy("own", URL, null, null), errors);

		assertChange(made, ProxyMode.OWN, URL, null, null, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@Test
	void forMakeGivesTheOwnProxyWithoutAProxyPasswordWhenTheBodyGivesTheProxyUsernameOnly() {
		ProxyChange made = ConnectorProxyRules.forMake(proxy("own", URL, USERNAME, null), errors);

		assertChange(made, ProxyMode.OWN, URL, USERNAME, null, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesInsideTheLimits")
	void forMakeGivesTheOwnProxyWhenEachFieldIsInsideItsLimits(String form, String url, String username,
			String proxyPassword) {
		ProxyChange made = ConnectorProxyRules.forMake(proxy("own", url, username, proxyPassword), errors);

		assertChange(made, ProxyMode.OWN, url, username, proxyPassword, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	static Stream<Arguments> valuesInsideTheLimits() {
		return Stream.of(arguments("a proxy URL without a port", "http://proxy.acme.com", null, null),
				arguments("a proxy URL with a host name without a dot", "http://proxy:3128", null, null),
				arguments("a proxy URL with an IP address", "http://10.20.30.40:8080", null, null),
				arguments("a proxy URL with the port 1", "http://proxy.acme.com:1", null, null),
				arguments("a proxy URL with the port 65535", "http://proxy.acme.com:65535", null, null),
				arguments("a proxy URL of 255 characters", urlWithLength(255), null, null),
				arguments("a proxy username of 1 character", URL, "u", null),
				arguments("a proxy username of 255 characters", URL, "u".repeat(255), null),
				arguments("a proxy password of 1 character", URL, USERNAME, "p"),
				arguments("a proxy password of 255 characters", URL, USERNAME, "p".repeat(255)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatAreNoJsonObject")
	void forMakeGivesWrongTypeOfProxyWhenTheValueIsNoJsonObject(String form, Object value) {
		ProxyChange made = ConnectorProxyRules.forMake(value, errors);

		assertThat(made).as("the connector proxy").isNull();
		assertThat(errors).as("the field errors").containsExactly(new FieldError("proxy", FieldProblem.WRONG_TYPE));
	}

	static Stream<Arguments> valuesThatAreNoJsonObject() {
		return Stream.of(arguments("a text", "inherit"), arguments("a number", 42), arguments("a boolean", true),
				arguments("a JSON array", List.of("inherit")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldRuleBreaks")
	void forMakeGivesTheFieldErrorAndNoConnectorProxyWhenAFieldOfTheProxyBreaksARule(String form,
			Map<String, Object> value, FieldError error) {
		ProxyChange made = ConnectorProxyRules.forMake(value, errors);

		assertThat(made).as("the connector proxy").isNull();
		assertThat(errors).as("the field errors").containsExactly(error);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("fieldRuleBreaks")
	void forChangeGivesTheFieldErrorAndNoConnectorProxyWhenAFieldOfTheProxyBreaksARule(String form,
			Map<String, Object> value, FieldError error) {
		ProxyChange changed = ConnectorProxyRules.forChange(value, STORED_INHERIT, errors);

		assertThat(changed).as("the connector proxy").isNull();
		assertThat(errors).as("the field errors").containsExactly(error);
	}

	static Stream<Arguments> fieldRuleBreaks() {
		return Stream.of(
				arguments("no mode", proxyWithout("mode", proxy("own", null, null, null)),
						error("proxy.mode", FieldProblem.MISSING_FIELD)),
				arguments("a mode that is null", proxyWith("mode", null, proxy("own", null, null, null)),
						error("proxy.mode", FieldProblem.MISSING_FIELD)),
				arguments("a mode that is no text", proxyWith("mode", 1, proxy("own", null, null, null)),
						error("proxy.mode", FieldProblem.WRONG_TYPE)),
				arguments("a mode that core does not know", proxy("auto", null, null, null),
						error("proxy.mode", FieldProblem.WRONG_FORM)),
				arguments("own without a proxy URL", proxy("own", null, null, null),
						error("proxy.url", FieldProblem.MISSING_FIELD)),
				arguments("a proxy URL that is no text", proxyWith("url", 3128, proxy("own", null, null, null)),
						error("proxy.url", FieldProblem.WRONG_TYPE)),
				arguments("a proxy URL of 256 characters", proxy("own", urlWithLength(256), null, null),
						error("proxy.url", FieldProblem.OUTSIDE_LIMITS)),
				arguments("a proxy URL with the scheme https", proxy("own", "https://proxy.acme.com:3128", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL with the scheme socks5",
						proxy("own", "socks5://proxy.acme.com:1080", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL without a scheme", proxy("own", "proxy.acme.com:3128", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL without a host", proxy("own", "http://:3128", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL with the port 0", proxy("own", "http://proxy.acme.com:0", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL with the port 65536", proxy("own", "http://proxy.acme.com:65536", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL with a username",
						proxy("own", "http://oc-proxy@proxy.acme.com:3128", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL with a path", proxy("own", "http://proxy.acme.com:3128/proxy", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy URL with a query", proxy("own", "http://proxy.acme.com:3128?mode=fast", null, null),
						error("proxy.url", FieldProblem.WRONG_FORM)),
				arguments("a proxy username that is no text", proxyWith("username", 7, proxy("own", URL, null, null)),
						error("proxy.username", FieldProblem.WRONG_TYPE)),
				arguments("an empty proxy username", proxy("own", URL, "", null),
						error("proxy.username", FieldProblem.OUTSIDE_LIMITS)),
				arguments("a proxy username of 256 characters", proxy("own", URL, "u".repeat(256), null),
						error("proxy.username", FieldProblem.OUTSIDE_LIMITS)),
				arguments("a proxy username with a control character", proxy("own", URL, "oc\tproxy", null),
						error("proxy.username", FieldProblem.CONTROL_CHARACTER)),
				arguments("a proxy password without a proxy username", proxy("own", URL, null, newPassword()),
						error("proxy.username", FieldProblem.MISSING_FIELD)),
				arguments("a proxy password that is no text",
						proxyWith("password", 1234, proxy("own", URL, USERNAME, null)),
						error("proxy.password", FieldProblem.WRONG_TYPE)),
				arguments("an empty proxy password", proxy("own", URL, USERNAME, ""),
						error("proxy.password", FieldProblem.OUTSIDE_LIMITS)),
				arguments("a proxy password of 256 characters", proxy("own", URL, USERNAME, "p".repeat(256)),
						error("proxy.password", FieldProblem.OUTSIDE_LIMITS)),
				arguments("the mask as the proxy password", proxy("own", URL, USERNAME, MASK),
						error("proxy.password", FieldProblem.MASK_VALUE)),
				arguments("inherit with a proxy URL", proxy("inherit", URL, null, null),
						error("proxy.url", FieldProblem.UNKNOWN_FIELD)),
				arguments("none with a proxy URL", proxy("none", URL, null, null),
						error("proxy.url", FieldProblem.UNKNOWN_FIELD)),
				arguments("inherit with a proxy username", proxy("inherit", null, USERNAME, null),
						error("proxy.username", FieldProblem.UNKNOWN_FIELD)),
				arguments("none with a proxy username", proxy("none", null, USERNAME, null),
						error("proxy.username", FieldProblem.UNKNOWN_FIELD)),
				arguments("inherit with a proxy password", proxy("inherit", null, null, newPassword()),
						error("proxy.password", FieldProblem.UNKNOWN_FIELD)),
				arguments("none with a proxy password", proxy("none", null, null, newPassword()),
						error("proxy.password", FieldProblem.UNKNOWN_FIELD)),
				arguments("a field that the proxy does not have",
						proxyWith("host", "proxy.acme.com", proxy("own", URL, null, null)),
						error("proxy.host", FieldProblem.UNKNOWN_FIELD)));
	}

	/** 1 result names each field that breaks a rule; the order of the 2 errors is not part of the rule. */
	@Test
	void forMakeGivesAnErrorForEachFieldThatBreaksARuleWhenTwoFieldsOfTheProxyBreakARule() {
		ProxyChange made = ConnectorProxyRules.forMake(proxy("own", "https://proxy.acme.com:3128", "oc\tproxy", null),
				errors);

		assertThat(made).as("the connector proxy").isNull();
		assertThat(errors).as("the field errors").containsExactlyInAnyOrder(
				error("proxy.url", FieldProblem.WRONG_FORM), error("proxy.username", FieldProblem.CONTROL_CHARACTER));
	}

	@Test
	void forChangeKeepsTheProxyPasswordWhenTheChangeHasTheSameProxyUrlAndTheProxyUsernameWithoutAProxyPassword() {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", URL, USERNAME, null),
				STORED_OWN_WITH_PASSWORD, errors);

		assertChange(changed, ProxyMode.OWN, URL, USERNAME, null, true);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@Test
	void forChangeKeepsTheProxyPasswordWhenTheChangeHasTheSameProxyUrlAndANewProxyUsernameWithoutAProxyPassword() {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", URL, NEW_USERNAME, null),
				STORED_OWN_WITH_PASSWORD, errors);

		assertChange(changed, ProxyMode.OWN, URL, NEW_USERNAME, null, true);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@Test
	void forChangeGivesMissingFieldOfTheProxyPasswordWhenANewProxyUrlWithAProxyUsernameHasNoProxyPasswordAndOneIsKept() {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", NEW_URL, USERNAME, null),
				STORED_OWN_WITH_PASSWORD, errors);

		assertThat(changed).as("the connector proxy").isNull();
		assertThat(errors).as("the field errors")
			.containsExactly(error("proxy.password", FieldProblem.MISSING_FIELD));
	}

	/** The comparison of the proxy URLs is exact, so a host in other upper case and lower case is a new proxy URL. */
	@Test
	void forChangeGivesMissingFieldOfTheProxyPasswordWhenTheProxyUrlDiffersOnlyInTheCaseOfTheHostAndOneIsKept() {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", "http://PROXY.acme.com:3128", USERNAME, null),
				STORED_OWN_WITH_PASSWORD, errors);

		assertThat(changed).as("the connector proxy").isNull();
		assertThat(errors).as("the field errors")
			.containsExactly(error("proxy.password", FieldProblem.MISSING_FIELD));
	}

	@Test
	void forChangeGivesTheNewProxyPasswordWithoutTheKeptOneWhenANewProxyUrlGivesTheProxyPassword() {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", NEW_URL, USERNAME, password),
				STORED_OWN_WITH_PASSWORD, errors);

		assertChange(changed, ProxyMode.OWN, NEW_URL, USERNAME, password, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@Test
	void forChangeGivesTheNewProxyPasswordWithoutTheKeptOneWhenTheSameProxyUrlGivesANewProxyPassword() {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", URL, USERNAME, password),
				STORED_OWN_WITH_PASSWORD, errors);

		assertChange(changed, ProxyMode.OWN, URL, USERNAME, password, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("storedProxiesWithoutAKeptPassword")
	void forChangeGivesTheNewProxyUrlWithoutAProxyPasswordWhenNoProxyPasswordIsKept(String form,
			ConnectorProxy stored) {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", NEW_URL, USERNAME, null), stored, errors);

		assertChange(changed, ProxyMode.OWN, NEW_URL, USERNAME, null, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	static Stream<Arguments> storedProxiesWithoutAKeptPassword() {
		return Stream.of(arguments("inherit", STORED_INHERIT), arguments("none", STORED_NONE),
				arguments("own with a proxy username and no proxy password",
						new ConnectorProxy(ProxyMode.OWN, URL, USERNAME, false)),
				arguments("own without a proxy username", new ConnectorProxy(ProxyMode.OWN, URL, null, false)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { URL, NEW_URL })
	void forChangeKeepsNoProxyPasswordWhenTheChangeHasNoProxyUsername(String url) {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy("own", url, null, null), STORED_OWN_WITH_PASSWORD,
				errors);

		assertChange(changed, ProxyMode.OWN, url, null, null, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "inherit", "none" })
	void forChangeKeepsNoProxyPasswordWhenTheChangeIsToInheritOrNone(String mode) {
		ProxyChange changed = ConnectorProxyRules.forChange(proxy(mode, null, null, null), STORED_OWN_WITH_PASSWORD,
				errors);

		assertChange(changed, modeOf(mode), null, null, null, false);
		assertThat(errors).as("the field errors").isEmpty();
	}

	@Test
	void forChangeGivesInheritWithoutTheKeptProxyPasswordWhenTheProxyIsAJsonNull() {
		ProxyChange changed = ConnectorProxyRules.forChange(null, STORED_OWN_WITH_PASSWORD, errors);

		assertChange(changed, ProxyMode.INHERIT, null, null, null, false);
		assertThat(errors).as("the field errors").isEmpty();
		assertThat(ConnectorProxyRules.sendsThroughAnotherProxy(STORED_OWN_WITH_PASSWORD, changed))
			.as("another proxy")
			.isTrue();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThroughAnotherProxy")
	void sendsThroughAnotherProxyReturnsTrueWhenTheChangeSendsTheRequestsThroughAnotherProxy(String form,
			ConnectorProxy stored, ProxyChange after) {
		assertThat(ConnectorProxyRules.sendsThroughAnotherProxy(stored, after)).as("another proxy").isTrue();
	}

	static Stream<Arguments> changesThroughAnotherProxy() {
		return Stream.of(arguments("inherit to own", STORED_INHERIT, changeTo(ProxyMode.OWN, URL, USERNAME)),
				arguments("none to own", STORED_NONE, changeTo(ProxyMode.OWN, URL, USERNAME)),
				arguments("own to inherit", STORED_OWN_WITH_PASSWORD, changeTo(ProxyMode.INHERIT, null, null)),
				arguments("none to inherit", STORED_NONE, changeTo(ProxyMode.INHERIT, null, null)),
				arguments("own to own with another proxy URL", STORED_OWN_WITH_PASSWORD,
						changeTo(ProxyMode.OWN, NEW_URL, USERNAME)),
				arguments("own to own with a proxy URL that differs only in the case of the host",
						STORED_OWN_WITH_PASSWORD, changeTo(ProxyMode.OWN, "http://PROXY.acme.com:3128", USERNAME)),
				arguments("own to own with the default port written out", new ConnectorProxy(ProxyMode.OWN,
						"http://proxy.acme.com", USERNAME, true), changeTo(ProxyMode.OWN, "http://proxy.acme.com:80",
								USERNAME)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesThroughTheSameProxy")
	void sendsThroughAnotherProxyReturnsFalseWhenTheChangeKeepsTheProxy(String form, ConnectorProxy stored,
			ProxyChange after) {
		assertThat(ConnectorProxyRules.sendsThroughAnotherProxy(stored, after)).as("another proxy").isFalse();
	}

	static Stream<Arguments> changesThroughTheSameProxy() {
		return Stream.of(arguments("inherit to inherit", STORED_INHERIT, changeTo(ProxyMode.INHERIT, null, null)),
				arguments("none to none", STORED_NONE, changeTo(ProxyMode.NONE, null, null)),
				arguments("own to own with the same proxy URL and proxy username", STORED_OWN_WITH_PASSWORD,
						changeTo(ProxyMode.OWN, URL, USERNAME)),
				arguments("own to own with only a new proxy username", STORED_OWN_WITH_PASSWORD,
						changeTo(ProxyMode.OWN, URL, NEW_USERNAME)),
				arguments("own to own with only a new proxy password", STORED_OWN_WITH_PASSWORD,
						new ProxyChange(ProxyMode.OWN, URL, USERNAME, newPassword(), false)),
				arguments("own to own without the proxy username", STORED_OWN_WITH_PASSWORD,
						changeTo(ProxyMode.OWN, URL, null)));
	}

	/**
	 * With {@code none}, the requests go without a proxy, so no new party gets a request and no kept credential gets a
	 * new address.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("storedProxiesBeforeNone")
	void sendsThroughAnotherProxyReturnsFalseWhenTheChangeSetsNone(String form, ConnectorProxy stored) {
		assertThat(ConnectorProxyRules.sendsThroughAnotherProxy(stored, changeTo(ProxyMode.NONE, null, null)))
			.as("another proxy").isFalse();
	}

	static Stream<Arguments> storedProxiesBeforeNone() {
		return Stream.of(arguments("inherit to none", STORED_INHERIT),
				arguments("own to none", STORED_OWN_WITH_PASSWORD));
	}

	/** A log line can show the text of a record; the proxy URL is an address of the network of the owner. */
	@Test
	void connectorProxyToStringShowsNoProxyUrlAndNoProxyUsername() {
		String url = randomUrl();
		String username = "user-" + UUID.randomUUID();

		String text = new ConnectorProxy(ProxyMode.OWN, url, username, true).toString();

		assertThat(text).as("the text of the connector proxy").doesNotContain(url).doesNotContain(username);
	}

	/** A log line can show the text of a record, and the new proxy password is a secret. */
	@Test
	void proxyChangeToStringShowsNoProxyUrlNoProxyUsernameAndNoProxyPassword() {
		String url = randomUrl();
		String username = "user-" + UUID.randomUUID();

		String text = new ProxyChange(ProxyMode.OWN, url, username, password, false).toString();

		assertThat(text).as("the text of the change of the proxy").doesNotContain(url).doesNotContain(username)
			.doesNotContain(password);
	}

	/** Each component of the connector proxy that the rules accepted. */
	private static void assertChange(ProxyChange change, ProxyMode mode, String url, String username,
			String newPassword, boolean keepPassword) {
		assertThat(change).as("the connector proxy").isNotNull();
		assertThat(change.mode()).as("the mode").isEqualTo(mode);
		assertThat(change.url()).as("the proxy URL").isEqualTo(url);
		assertThat(change.username()).as("the proxy username").isEqualTo(username);
		assertThat(change.newPassword()).as("the new proxy password").isEqualTo(newPassword);
		assertThat(change.keepPassword()).as("the kept proxy password stays").isEqualTo(keepPassword);
	}

	/**
	 * The JSON form of the field {@code proxy}, as a map with each field that is not {@code null}.
	 *
	 * @param mode the text of the mode
	 */
	private static Map<String, Object> proxy(String mode, String url, String username, String proxyPassword) {
		Map<String, Object> proxy = new LinkedHashMap<>();
		proxy.put("mode", mode);
		proxy.put("url", url);
		proxy.put("username", username);
		proxy.put("password", proxyPassword);
		proxy.values().removeIf(value -> value == null);
		return proxy;
	}

	/** The JSON form with the field set to the value, also to a JSON {@code null} or a value of another JSON type. */
	private static Map<String, Object> proxyWith(String field, Object value, Map<String, Object> proxy) {
		Map<String, Object> changed = new LinkedHashMap<>(proxy);
		changed.put(field, value);
		return changed;
	}

	/** The JSON form without the field. */
	private static Map<String, Object> proxyWithout(String field, Map<String, Object> proxy) {
		Map<String, Object> changed = new LinkedHashMap<>(proxy);
		changed.remove(field);
		return changed;
	}

	/** A connector proxy after a change without a new proxy password, as the rules accept it. */
	private static ProxyChange changeTo(ProxyMode mode, String url, String username) {
		return new ProxyChange(mode, url, username, null, false);
	}

	private static FieldError error(String field, FieldProblem problem) {
		return new FieldError(field, problem);
	}

	/** The mode with the text, from the constants of the test and not from the lookup of the type. */
	private static ProxyMode modeOf(String text) {
		return switch (text) {
			case "inherit" -> ProxyMode.INHERIT;
			case "own" -> ProxyMode.OWN;
			case "none" -> ProxyMode.NONE;
			default -> throw new IllegalArgumentException("No mode of the test has the text " + text + ".");
		};
	}

	/**
	 * A proxy URL of exactly the length, with a host name of labels of at most 63 characters and the port 3128. The
	 * host name has 253 characters or less for each length of the tests.
	 */
	private static String urlWithLength(int length) {
		String start = "http://" + "a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + ".";
		String end = ":3128";
		return start + "d".repeat(length - start.length() - end.length()) + end;
	}

	/** A proxy URL with a random host name, which occurs in no other place. */
	private static String randomUrl() {
		return "http://proxy-" + UUID.randomUUID() + ".acme.com:3128";
	}

	/** A new random proxy password, so that the plaintext of each case is unique and fixed nowhere in the code. */
	private static String newPassword() {
		return "Proxy-" + UUID.randomUUID();
	}

}
