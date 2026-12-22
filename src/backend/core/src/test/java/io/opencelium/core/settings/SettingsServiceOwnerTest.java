package io.opencelium.core.settings;

import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.settings.SettingsService.SettingTemplate;
import io.opencelium.core.settings.SettingsService.SettingValue;
import io.opencelium.core.tenant.CurrentTenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.only;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The settings service gives and changes only the settings of the owners that the caller names: the owners whose
 * permission rule the OpenCelium user of the request passes. A change of a setting of another owner is refused before
 * the service reads a database value or keeps a secret. The checks of the values can take a long time, so the service
 * asks the caller for the permitted owners again directly before the change, and it refuses a change of an owner that
 * is no longer permitted before it keeps a secret. In the self-host mode the 2 permission rules accept the same
 * OpenCelium users, so a request through the settings API cannot name 1 owner only; these cases call the service.
 */
class SettingsServiceOwnerTest {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	private static final SettingDefinition PORT = new SettingDefinition("broker.port", SettingType.INTEGER, 5672, 1,
			65535);

	private static final SettingDefinition COLOUR = new SettingDefinition("team.colour", SettingType.TEXT, "teal", 1,
			20, null, null, SettingOwner.TENANT);

	private static final SettingDefinition INSTALLATION_ACCOUNTS = new SettingDefinition("remote.accounts",
			SettingType.LIST, List.of(), 0, 5, accounts(), null);

	private static final SettingDefinition TENANT_ACCOUNTS = new SettingDefinition("team.accounts", SettingType.LIST,
			List.of(), 0, 5, accounts(), null, SettingOwner.TENANT);

	private final SettingsRepository repository = mock(SettingsRepository.class);

	private final TenantSettingsRepository tenantRepository = mock(TenantSettingsRepository.class);

	private final SecretProvider secrets = mock(SecretProvider.class);

	private final CurrentTenant currentTenant = mock(CurrentTenant.class);

	private final SettingsService settings = new SettingsService(
			new SettingRegistry(List.of(PORT, COLOUR, INSTALLATION_ACCOUNTS, TENANT_ACCOUNTS)), repository,
			tenantRepository, secrets, currentTenant);

	@BeforeEach
	void bindTheTenant() {
		when(currentTenant.get()).thenReturn(TENANT);
		when(repository.installationValues()).thenReturn(Optional.empty());
		when(tenantRepository.values(TENANT)).thenReturn(Optional.empty());
	}

	@Test
	void changeThrowsAccessDeniedExceptionAndReadsNothingWhenTheChangeHasATenantSettingAndOnlyTheInstallationIsPermitted() {
		Map<String, Object> change = Map.of("team", Map.of("colour", "crimson"));

		assertThatExceptionOfType(AccessDeniedException.class)
			.isThrownBy(() -> settings.change(change, () -> EnumSet.of(SettingOwner.INSTALLATION)));

		verifyNoInteractions(repository, tenantRepository, secrets);
	}

	@Test
	void changeThrowsAccessDeniedExceptionAndReadsNothingWhenTheChangeHasAnInstallationSettingAndOnlyTheTenantIsPermitted() {
		Map<String, Object> change = Map.of("broker", Map.of("port", 5673));

		assertThatExceptionOfType(AccessDeniedException.class)
			.isThrownBy(() -> settings.change(change, () -> EnumSet.of(SettingOwner.TENANT)));

		verifyNoInteractions(repository, tenantRepository, secrets);
	}

	@Test
	void changeThrowsMixedOwnersExceptionAndReadsNothingWhenTheChangeHasSettingsOfTheTwoOwners() {
		Map<String, Object> change = Map.of("broker", Map.of("port", 5673), "team", Map.of("colour", "crimson"));

		assertThatExceptionOfType(MixedOwnersException.class)
			.isThrownBy(() -> settings.change(change, () -> EnumSet.allOf(SettingOwner.class)));

		verifyNoInteractions(repository, tenantRepository, secrets);
	}

	@Test
	void changeThrowsAccessDeniedExceptionAndKeepsNothingWhenTheOwnerIsNoLongerPermittedAfterTheChecksOfTheValues() {
		Map<String, Object> change = Map.of("remote", Map.of("accounts", List
			.of(Map.of("id", "a", "address", "https://a.example.com", "password", "Pw-" + UUID.randomUUID()))));
		Iterator<Set<SettingOwner>> permitted = List
			.<Set<SettingOwner>>of(EnumSet.allOf(SettingOwner.class), EnumSet.noneOf(SettingOwner.class))
			.iterator();

		assertThatExceptionOfType(AccessDeniedException.class)
			.isThrownBy(() -> settings.change(change, permitted::next));

		verify(repository, only()).installationValues();
		verifyNoInteractions(tenantRepository, secrets);
	}

	@Test
	void readGivesOnlyTheTenantSettingsWhenOnlyTheTenantIsPermitted() {
		List<SettingValue> read = settings.read(EnumSet.of(SettingOwner.TENANT));

		assertThat(read).extracting(SettingValue::key).containsExactlyInAnyOrder("team.colour", "team.accounts");
		verifyNoInteractions(repository);
	}

	@Test
	void readGivesOnlyTheInstallationSettingsWhenOnlyTheInstallationIsPermitted() {
		List<SettingValue> read = settings.read(EnumSet.of(SettingOwner.INSTALLATION));

		assertThat(read).extracting(SettingValue::key).containsExactlyInAnyOrder("broker.port", "remote.accounts");
		verifyNoInteractions(tenantRepository);
	}

	@Test
	void templatesGivesOnlyTheListSettingsOfTheOwnerWhenOnlyThatOwnerIsPermitted() {
		assertThat(settings.templates(EnumSet.of(SettingOwner.TENANT))).extracting(SettingTemplate::key)
			.containsExactly("team.accounts");
		assertThat(settings.templates(EnumSet.of(SettingOwner.INSTALLATION))).extracting(SettingTemplate::key)
			.containsExactly("remote.accounts");
	}

	/** A list of accounts, each with an ID, an address and a password for the address. */
	private static SettingList accounts() {
		return new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
				new ItemField("address", SettingType.TEXT, null, 1, 200),
				new ItemField("password", SettingType.SECRET, null, 1, 100)), "id", "password", "address");
	}

}
