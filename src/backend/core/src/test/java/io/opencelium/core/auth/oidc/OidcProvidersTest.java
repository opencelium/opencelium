package io.opencelium.core.auth.oidc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.settings.SettingList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rule of the OIDC login strategy for the OIDC providers of a change: an issuer URL with HTTPS, a provider ID that
 * can be a part of a path, and no OIDC provider in the cloud mode. The items of the cases have the form of a change
 * that the list of the setting accepts.
 * <p>
 * Each field of an OIDC provider except the client secret has an example for the template of the settings API, and an
 * OIDC provider made of the examples passes the rule: a Keycloak provider with an HTTPS issuer URL, with role mapping.
 * The 2 fields of role mapping come after the other fields.
 * <p>
 * Role mapping needs the group claim and a role map together: the rule refuses a role map without a group claim, and a
 * group claim without a role map. Each role of the role map is {@code ADMIN} or {@code MEMBER}.
 */
class OidcProvidersTest {

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private final OidcProviders selfHost = new OidcProviders(DeploymentMode.SELF_HOST);

	@Test
	void validateAcceptsAProviderWhenTheIssuerUrlHasHttps() {
		assertThat(selfHost.validate(List.of(provider("kc", ISSUER_URL)))).isTrue();
		assertThat(selfHost.validate(List.of(provider("kc", "https://idp.example.com:8443/realms/oc")))).isTrue();
	}

	@Test
	void validateAcceptsTwoProvidersWhenEachIssuerUrlHasHttps() {
		assertThat(selfHost.validate(
				List.of(provider("kc", ISSUER_URL), provider("kc2", "https://login.example.org/tenant-2/v2.0"))))
			.isTrue();
	}

	@Test
	void validateRefusesAProviderWhenTheIssuerUrlHasHttp() {
		assertThat(selfHost.validate(List.of(provider("kc", "http://idp.example.com/realms/oc")))).isFalse();
	}

	@Test
	void validateRefusesTheListWhenOneOfTwoIssuerUrlsHasHttp() {
		assertThat(selfHost
			.validate(List.of(provider("kc", ISSUER_URL), provider("kc2", "http://login.example.org/tenant-2"))))
			.isFalse();
	}

	@Test
	void validateRefusesAProviderWhenTheIssuerUrlHasAnotherSchemeOrNone() {
		assertThat(selfHost.validate(List.of(provider("kc", "ftp://idp.example.com/realms/oc")))).isFalse();
		assertThat(selfHost.validate(List.of(provider("kc", "idp.example.com/realms/oc")))).isFalse();
	}

	@Test
	void validateRefusesAProviderWhenTheIssuerUrlHasNoHost() {
		assertThat(selfHost.validate(List.of(provider("kc", "https:///realms/oc")))).isFalse();
		assertThat(selfHost.validate(List.of(provider("kc", "https:idp.example.com")))).isFalse();
	}

	@Test
	void validateRefusesAProviderWhenTheIssuerUrlIsNotAUrl() {
		assertThat(selfHost.validate(List.of(provider("kc", "https://idp example.com/realms/oc")))).isFalse();
	}

	@Test
	void validateAcceptsAProviderIdWhenItHasLettersAToZDigitsAndHyphens() {
		for (String id : new String[] { "kc", "kc-2", "0", "entra-id-prod", "a".repeat(40) }) {
			assertThat(selfHost.validate(List.of(provider(id, ISSUER_URL)))).as("the provider ID %s", id).isTrue();
		}
	}

	@Test
	void validateRefusesAProviderIdWhenItHasAnotherCharacter() {
		for (String id : new String[] { "KC", "Kc", "kc_2", "kc.2", "kc 2", "kc/2", "kc%2F", "kç" }) {
			assertThat(selfHost.validate(List.of(provider(id, ISSUER_URL)))).as("the provider ID %s", id).isFalse();
		}
	}

	@Test
	void validateRefusesAProviderIdWhenItStartsOrEndsWithAHyphen() {
		assertThat(selfHost.validate(List.of(provider("-kc", ISSUER_URL)))).isFalse();
		assertThat(selfHost.validate(List.of(provider("kc-", ISSUER_URL)))).isFalse();
	}

	@Test
	void validateRefusesAProviderIdWhenItHasMoreThan40Characters() {
		assertThat(selfHost.validate(List.of(provider("a".repeat(41), ISSUER_URL)))).isFalse();
	}

	@Test
	void validateRefusesAProviderWhenTheModeIsCloud() {
		var cloud = new OidcProviders(DeploymentMode.CLOUD);

		assertThat(cloud.validate(List.of(provider("kc", ISSUER_URL)))).isFalse();
	}

	@Test
	void itemsHaveAnExampleForEachFieldAndNullWhenTheFieldIsTheClientSecret() {
		Map<String, Object> examples = examplesOf(OidcProviders.ITEMS);

		assertThat(examples).containsEntry("client-secret", null);
		examples.remove("client-secret");
		assertThat(examples).as("the examples of the fields that are not a secret").isNotEmpty()
			.doesNotContainValue(null);
	}

	@Test
	void validateAcceptsTheItemOfTheExamplesWhenTheModeIsSelfHost() {
		Map<String, Object> item = examplesOf(OidcProviders.ITEMS);
		item.remove("client-secret");

		assertThat(selfHost.validate(List.of(item))).isTrue();
	}

	@Test
	void itemsHaveTheExampleOfAKeycloakProviderInTheOrderOfTheFields() {
		Map<String, Object> expected = new LinkedHashMap<>();
		expected.put("id", "keycloak");
		expected.put("display-name", "Keycloak");
		expected.put("issuer-url", "https://login.example.com/realms/main");
		expected.put("client-id", "opencelium");
		expected.put("client-secret", null);
		expected.put("email-link", false);
		expected.put("group-claim", "groups");
		expected.put("role-map", List.of(Map.of("group", "opencelium-admins", "role", "ADMIN")));

		assertThat(examplesOf(OidcProviders.ITEMS)).containsExactlyEntriesOf(expected);
	}

	@Test
	void validateRefusesAProviderWhenItHasARoleMapWithoutAGroupClaim() {
		Map<String, Object> provider = withRoleMapping(provider("kc", ISSUER_URL));
		provider.remove("group-claim");

		assertThat(selfHost.validate(List.of(provider))).isFalse();
	}

	@Test
	void validateRefusesAProviderWhenItHasAGroupClaimWithoutARoleMap() {
		Map<String, Object> provider = withRoleMapping(provider("kc", ISSUER_URL));
		provider.remove("role-map");

		assertThat(selfHost.validate(List.of(provider))).isFalse();
	}

	@Test
	void validateRefusesAProviderWhenARoleOfTheRoleMapIsNotAdminOrMember() {
		for (String role : new String[] { "OWNER", "admin", "Member", "ROLE_ADMIN" }) {
			Map<String, Object> provider = withRoleMapping(provider("kc", ISSUER_URL));
			provider.put("role-map", List.of(roleMapItem("opencelium-admins", "ADMIN"), roleMapItem("staff", role)));

			assertThat(selfHost.validate(List.of(provider))).as("the role %s", role).isFalse();
		}
	}

	@Test
	void validateRefusesTheListWhenTheSecondProviderHasARoleMapWithoutAGroupClaim() {
		Map<String, Object> second = withRoleMapping(provider("kc2", "https://login.example.org/tenant-2/v2.0"));
		second.remove("group-claim");

		assertThat(selfHost.validate(List.of(withRoleMapping(provider("kc", ISSUER_URL)), second))).isFalse();
	}

	/**
	 * The OIDC provider with role mapping: the group claim {@code groups}, and a role map that maps 1 group to
	 * {@code ADMIN} and 1 group to {@code MEMBER}. A group of an IdP is any text.
	 */
	private static Map<String, Object> withRoleMapping(Map<String, Object> provider) {
		provider.put("group-claim", "groups");
		provider.put("role-map", List.of(roleMapItem("opencelium-admins", "ADMIN"), roleMapItem("staff", "MEMBER")));
		return provider;
	}

	/** 1 item of a role map, as the JSON parser gives it. */
	private static Map<String, Object> roleMapItem(String group, String role) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("group", group);
		item.put("role", role);
		return item;
	}

	/** The example of each field of the list, by the name of the field, in the order of the fields. */
	private static Map<String, Object> examplesOf(SettingList list) {
		Map<String, Object> examples = new LinkedHashMap<>();
		list.fields().forEach(field -> examples.put(field.name(), field.example()));
		return examples;
	}

	/** An OIDC provider of a change with each field, as the JSON parser gives it, with a new random client secret. */
	private static Map<String, Object> provider(String id, String issuerUrl) {
		Map<String, Object> provider = new LinkedHashMap<>();
		provider.put("id", id);
		provider.put("display-name", "Keycloak " + id);
		provider.put("issuer-url", issuerUrl);
		provider.put("client-id", "core");
		provider.put("client-secret", UUID.randomUUID().toString());
		provider.put("email-link", false);
		return provider;
	}

}
