package io.opencelium.core.dispatch.startdata;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.data.mapping.MappingException;
import org.springframework.stereotype.Service;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.secrets.run.EncryptedStartData;
import io.opencelium.core.secrets.run.SecretNotReadableException;
import io.opencelium.core.secrets.run.StartDataCipher;
import io.opencelium.core.tenant.CurrentTenant;

@Service
public class WaitingStartData {

	private static final Log log = LogFactory.getLog(WaitingStartData.class);

	/// A turn at the last moment must still find the start data.
	private static final Duration AFTER_THE_LATEST_START = Duration.ofMinutes(1);

	private final StartDataRepository startData;

	private final StartDataCipher cipher;

	private final CurrentTenant currentTenant;

	WaitingStartData(StartDataRepository startData, StartDataCipher cipher, CurrentTenant currentTenant) {
		this.startData = startData;
		this.cipher = cipher;
		this.currentTenant = currentTenant;
	}

	public void keep(String run, RunStartData ofTheCall, Instant startBefore) {
		EncryptedStartData encrypted = cipher.encrypt(run, StartDataForm.write(ofTheCall));
		startData.insert(new StartDataDocument(run, currentTenant.get().value(), encrypted.dekVersion(), encrypted.iv(),
				encrypted.ciphertext(), startBefore.plus(AFTER_THE_LATEST_START)));
	}

	/// Empty when core has no start data of the run, or cannot read it. The log then has the reason.
	public Optional<RunStartData> read(String run) {
		try {
			Optional<StartDataDocument> stored = startData.findByRun(run);
			if (stored.isEmpty()) {
				warn(run, "It does not exist.");
			}
			return stored.map(found -> StartDataForm.read(cipher.decrypt(run,
					new EncryptedStartData(found.dekVersion(), found.iv(), found.ciphertext()))));
		}
		catch (SecretNotReadableException | MappingException notReadable) {
			warn(run, notReadable.getMessage());
			return Optional.empty();
		}
	}

	public void delete(String run) {
		startData.delete(run);
	}

	/// The reason holds no value of the call.
	private static void warn(String run, String reason) {
		log.warn("The run " + run + " failed at its turn: core cannot read its start data. " + reason);
	}

}
