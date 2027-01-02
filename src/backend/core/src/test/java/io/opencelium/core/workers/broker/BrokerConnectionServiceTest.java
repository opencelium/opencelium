package io.opencelium.core.workers.broker;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.CorePublicKey;
import io.opencelium.core.settings.SettingReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Each read of a setting is 1 read of the database, so a change can come between the reads of 1 check. Core then makes no
/// connection at this check, so it sends no password to an address that the password does not belong to.
class BrokerConnectionServiceTest {

	@Test
	void checkMakesNoConnectionWhenThePasswordChangesWhileItReadsTheSettings() {
		SettingReader settings = mock(SettingReader.class);
		when(settings.secretReference("broker.password")).thenReturn(referenceOf("first"), referenceOf("second"));
		when(settings.host("broker.host")).thenReturn(Optional.of("rabbit.internal"));
		when(settings.optionalInteger("broker.port")).thenReturn(Optional.of(5672));
		when(settings.text("broker.virtual-host")).thenReturn(Optional.of("/"));
		when(settings.text("broker.username")).thenReturn(Optional.of("oc"));
		BrokerConnectionService broker = new BrokerConnectionService(settings, mock(SecretProvider.class),
				mock(CorePublicKey.class), _ -> {
				});

		broker.check();

		assertThat(broker.status().state()).isEqualTo("not-set");
	}

	private static Optional<SecretReference> referenceOf(String id) {
		return Optional.of(new SecretReference(TenantId.SYSTEM, id));
	}

}
