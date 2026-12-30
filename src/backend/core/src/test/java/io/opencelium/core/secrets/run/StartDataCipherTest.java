package io.opencelium.core.secrets.run;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.secrets.keys.DekAccess.DekUse;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.TenantTasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class StartDataCipherTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final String ANOTHER_RUN = "91c3e2b05d7f4a68b0c4f1aa27de6350";

	private static final String TITLE = "The printer of Alice is on fire";

	private static final byte[] START_DATA = ("{ \"title\": \"" + TITLE + "\" }").getBytes(StandardCharsets.UTF_8);

	private final Map<Integer, byte[]> deks = new HashMap<>();

	private final TenantRunner tenants = TenantRunnerFixture.inTheCloudMode();

	private final DekAccess access = mock(DekAccess.class);

	private final StartDataCipher cipher = new StartDataCipher(access, new CurrentTenant());

	private int newest;

	/// The 2 tenants have the same DEK here, so only the binding to the tenant refuses the start data of the other one.
	@BeforeEach
	void lendTheDek() {
		makeANewDek();
		given(access.use(any(TenantId.class), any()))
			.willAnswer(call -> lend(newest, call.<DekUse<Object>>getArgument(1)));
		given(access.use(any(TenantId.class), anyInt(), any()))
			.willAnswer(call -> lend(call.<Integer>getArgument(1), call.<DekUse<Object>>getArgument(2)));
	}

	@Test
	void decryptGivesTheSameBytesWhenTheTenantAndTheRunAreTheSame() {
		EncryptedStartData encrypted = encrypt(ACME, RUN);

		assertThat(decrypt(ACME, RUN, encrypted)).isEqualTo(START_DATA);
	}

	@Test
	void encryptGivesNoReadableTextOfTheStartData() {
		EncryptedStartData encrypted = encrypt(ACME, RUN);

		assertThat(encrypted.ciphertext()).as("the ciphertext").hasSizeGreaterThanOrEqualTo(START_DATA.length);
		assertThat(Bytes.contains(encrypted.ciphertext(), TITLE.getBytes(StandardCharsets.UTF_8)))
			.as("the ciphertext holds the title").isFalse();
	}

	/// 2 equal IVs with 1 DEK would show the difference of the 2 plaintexts.
	@Test
	void encryptUsesANewIvWhenItRunsTwice() {
		EncryptedStartData first = encrypt(ACME, RUN);
		EncryptedStartData second = encrypt(ACME, RUN);

		assertThat(first.iv()).as("the first IV").hasSize(12).isNotEqualTo(second.iv());
		assertThat(first.ciphertext()).as("the first ciphertext").isNotEqualTo(second.ciphertext());
	}

	@Test
	void decryptGivesTheSameBytesWhenTheTenantGotANewerDekInTheMeantime() {
		EncryptedStartData encrypted = encrypt(ACME, RUN);
		makeANewDek();

		assertThat(encrypted.dekVersion()).as("the version of the DEK").isEqualTo(1);
		assertThat(decrypt(ACME, RUN, encrypted)).isEqualTo(START_DATA);
		assertThat(encrypt(ACME, RUN).dekVersion()).as("the version of the DEK after the change").isEqualTo(2);
	}

	@Test
	void decryptRefusesTheStartDataWhenItIsTheOneOfAnotherRun() {
		assertRefused(ACME, ANOTHER_RUN, encrypt(ACME, RUN));
	}

	@Test
	void decryptRefusesTheStartDataWhenItIsTheOneOfAnotherTenant() {
		assertRefused(GLOBEX, RUN, encrypt(ACME, RUN));
	}

	@Test
	void decryptRefusesTheStartDataWhenOneBitOfTheCiphertextOrOfTheIvIsDifferent() {
		EncryptedStartData encrypted = encrypt(ACME, RUN);

		assertRefused(ACME, RUN, new EncryptedStartData(encrypted.dekVersion(), encrypted.iv(),
				withAnotherFirstBit(encrypted.ciphertext())));
		assertRefused(ACME, RUN, new EncryptedStartData(encrypted.dekVersion(), withAnotherFirstBit(encrypted.iv()),
				encrypted.ciphertext()));
	}

	@Test
	void decryptRefusesTheStartDataWhenTheTenantHasNoDekOfItsVersion() {
		EncryptedStartData encrypted = encrypt(ACME, RUN);

		assertRefused(ACME, RUN, new EncryptedStartData(2, encrypted.iv(), encrypted.ciphertext()));
	}

	/// A log line can show the text of the exception.
	private void assertRefused(TenantId tenant, String run, EncryptedStartData encrypted) {
		assertThatExceptionOfType(SecretNotReadableException.class).isThrownBy(() -> decrypt(tenant, run, encrypted))
			.withMessageNotContaining(TITLE)
			.withNoCause();
	}

	private static byte[] withAnotherFirstBit(byte[] bytes) {
		byte[] changed = bytes.clone();
		changed[0] ^= 1;
		return changed;
	}

	private EncryptedStartData encrypt(TenantId tenant, String run) {
		return TenantTasks.call(tenants, tenant, () -> cipher.encrypt(run, START_DATA.clone()));
	}

	private byte[] decrypt(TenantId tenant, String run, EncryptedStartData encrypted) {
		return TenantTasks.call(tenants, tenant, () -> cipher.decrypt(run, encrypted));
	}

	private void makeANewDek() {
		byte[] dek = new byte[32];
		new SecureRandom().nextBytes(dek);
		newest++;
		deks.put(newest, dek);
	}

	/// The real one also refuses a version without a DEK, and it takes the DEK away after the operation.
	private Object lend(int version, DekUse<Object> operation) {
		if (!deks.containsKey(version)) {
			throw new IllegalStateException("No data key of version " + version + " exists.");
		}
		byte[] lent = deks.get(version).clone();
		try {
			return operation.apply(version, lent);
		}
		finally {
			Arrays.fill(lent, (byte) 0);
		}
	}

}
