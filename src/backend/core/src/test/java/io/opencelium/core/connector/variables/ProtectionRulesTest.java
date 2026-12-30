package io.opencelium.core.connector.variables;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.proxy.ProxyMode;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ProtectionRulesTest {

	private static final String DESK = "https://desk.example.com:443";

	private static final String LOGIN = "https://login.example.com:8443";

	private static final String WITHOUT_TLS = "http://desk.example.com:80";

	private static final ConnectorGlobalVariable.Secret SECRET = new ConnectorGlobalVariable.Secret(
			new SecretReference(TenantId.of("tenant-a"), "secret-1"), Set.of(DESK, LOGIN, WITHOUT_TLS), "");

	@ParameterizedTest(name = "{0}")
	@MethodSource("connectionsThatKeepEachRule")
	void brokenByIsEmptyWhenTheConnectionKeepsEachRule(String description, ConnectionFields connection) {
		assertThat(ProtectionRules.brokenBy(connection, SECRET)).as(description).isEmpty();
	}

	static Stream<Arguments> connectionsThatKeepEachRule() {
		return Stream.of(arguments("each address of the secret", inherit(DESK, LOGIN, WITHOUT_TLS)),
				arguments("only 1 address of the secret", inherit(LOGIN)),
				arguments("http through the global proxy", inherit(WITHOUT_TLS)),
				arguments("http without a proxy", new ConnectionFields(true, ProxyMode.NONE, List.of(WITHOUT_TLS))),
				arguments("https through an own proxy", new ConnectionFields(true, ProxyMode.OWN, List.of(DESK, LOGIN))),
				arguments("no accepted address", new ConnectionFields(true, ProxyMode.OWN, List.of())));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("connectionsThatBreakOneRule")
	void brokenByGivesOnlyTheRuleWhenTheConnectionBreaksIt(String description, ConnectionFields connection,
			ProtectionRule rule) {
		assertThat(ProtectionRules.brokenBy(connection, SECRET)).as(description).containsExactly(rule);
	}

	static Stream<Arguments> connectionsThatBreakOneRule() {
		return Stream.of(
				arguments("no TLS certificate check", new ConnectionFields(false, ProxyMode.INHERIT, List.of(DESK)),
						ProtectionRule.TLS_CERTIFICATE_CHECK),
				arguments("no TLS certificate check for an http address",
						new ConnectionFields(false, ProxyMode.NONE, List.of(WITHOUT_TLS)),
						ProtectionRule.TLS_CERTIFICATE_CHECK),
				arguments("1 http address of 2 through an own proxy",
						new ConnectionFields(true, ProxyMode.OWN, List.of(DESK, WITHOUT_TLS)),
						ProtectionRule.HTTPS_BEHIND_AN_OWN_PROXY),
				arguments("another host", inherit(DESK, "https://other.example.com:443"),
						ProtectionRule.ADDRESS_OF_THE_SECRET),
				arguments("another port", inherit("https://desk.example.com:8443"),
						ProtectionRule.ADDRESS_OF_THE_SECRET),
				arguments("another scheme", inherit("http://desk.example.com:443"),
						ProtectionRule.ADDRESS_OF_THE_SECRET));
	}

	@Test
	void brokenByGivesEachRuleWhenTheConnectionBreaksAllOfThem() {
		ConnectionFields connection = new ConnectionFields(false, ProxyMode.OWN,
				List.of(DESK, "http://other.example.com:80"));

		assertThat(ProtectionRules.brokenBy(connection, SECRET)).containsExactlyInAnyOrder(
				ProtectionRule.TLS_CERTIFICATE_CHECK, ProtectionRule.HTTPS_BEHIND_AN_OWN_PROXY,
				ProtectionRule.ADDRESS_OF_THE_SECRET);
	}

	private static ConnectionFields inherit(String... acceptedAddresses) {
		return new ConnectionFields(true, ProxyMode.INHERIT, List.of(acceptedAddresses));
	}

}
