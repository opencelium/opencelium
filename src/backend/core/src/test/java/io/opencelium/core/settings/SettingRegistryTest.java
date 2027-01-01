package io.opencelium.core.settings;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The registry gives each declared setting by its setting key and knows the setting groups. A setting key that 2
 * definitions declare, or that has not the form group.name, and a wrong address of a secret stop the start.
 */
class SettingRegistryTest {

	private static final SettingDefinition PORT = new SettingDefinition("broker.port", SettingType.INTEGER, 5672, 1,
			65535);

	private static final SettingDefinition HOST = new SettingDefinition("broker.host", SettingType.HOST, null, 1, 253);

	@Test
	void constructorStopsWithTheSettingKeyWhenTwoDefinitionsDeclareIt() {
		var secondPort = new SettingDefinition("broker.port", SettingType.TEXT, "5672", 1, 255);

		assertThatThrownBy(() -> new SettingRegistry(List.of(PORT, HOST, secondPort)))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("broker.port");
	}

	@Test
	void definitionGivesTheDefinitionWhenTheSettingKeyIsKnown() {
		var registry = new SettingRegistry(List.of(PORT, HOST));

		assertThat(registry.definition("broker.port")).contains(PORT);
	}

	@Test
	void definitionsGivesEachDeclaredSettingWhenTheRegistryHasDefinitions() {
		var registry = new SettingRegistry(List.of(PORT, HOST));

		assertThat(registry.definitions()).containsExactlyInAnyOrder(HOST, PORT);
	}

	@Test
	void definitionIsEmptyWhenNoFeatureDeclaresTheSettingKey() {
		var registry = new SettingRegistry(List.of(PORT, HOST));

		assertThat(registry.definition("broker.vhost")).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "broker", "remote.accounts.password", ".port", "broker." })
	void constructorStopsWithTheSettingKeyWhenTheKeyHasNotOneDotBetweenGroupAndName(String key) {
		var odd = new SettingDefinition(key, SettingType.TEXT, null, 1, 255);

		assertThatThrownBy(() -> new SettingRegistry(List.of(PORT, odd))).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("'" + key + "'");
	}

	@Test
	void constructorStopsWithTheSettingKeysWhenAnAddressKeyHasNoDefinition() {
		var password = new SettingDefinition("broker.password", SettingType.TEXT, null, 1, 255)
				.withAddress("broker.hots");

		assertThatThrownBy(() -> new SettingRegistry(List.of(password, HOST))).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("broker.password").hasMessageContaining("broker.hots");
	}

	@ParameterizedTest(name = "secret of the {0}, address of the {1}")
	@CsvSource({ "TENANT, INSTALLATION", "INSTALLATION, TENANT", "TENANT, TENANT" })
	void constructorStopsWithTheSettingKeysWhenASecretOrItsAddressIsNotOfTheInstallation(SettingOwner secretOwner,
			SettingOwner addressOwner) {
		var host = new SettingDefinition("remote.host", SettingType.HOST, null, 1, 253, null, null, addressOwner);
		var password = new SettingDefinition("remote.password", SettingType.TEXT, null, 1, 255, null, null, secretOwner)
				.withAddress(host.key());

		assertThatThrownBy(() -> new SettingRegistry(List.of(password, host))).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("remote.password").hasMessageContaining("remote.host");
	}

	@Test
	void hasGroupIsTrueOnlyForTheGroupOfADeclaredSettingKey() {
		var registry = new SettingRegistry(List.of(PORT, HOST));

		assertThat(registry.hasGroup("broker")).isTrue();
		assertThat(registry.hasGroup("broker.port")).isFalse();
		assertThat(registry.hasGroup("brok")).isFalse();
		assertThat(registry.hasGroup("totp")).isFalse();
	}

}
