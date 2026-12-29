package io.opencelium.core.secrets.keys;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "root-key", propagate = false)
public final class KeyStartupException extends RuntimeException {

	public static final String RESTORE_OR_RESET = "Stored secrets were encrypted with a key this installation no"
			+ " longer has. Restore the original master key, or run an explicit secrets reset.";

	private final String action;

	KeyStartupException(String message, String action) {
		super(message);
		this.action = action;
	}

	static KeyStartupException restoreOrReset(String reason) {
		return new KeyStartupException(RESTORE_OR_RESET + "\n\n" + reason,
				"Start again with the original master key: set " + RootKeyResolver.ENV_VARIABLE
						+ ", point opencelium.master-key-file at the key file, or put the file back as <data-dir>/"
						+ RootKeyResolver.DATA_DIR_FILE_NAME + ". Do not replace it with a new key: a new key cannot"
						+ " read the stored secrets.");
	}

	static KeyStartupException damaged(String reason) {
		return new KeyStartupException(reason, "Restore the 'keys' collection from a database backup, or run an"
				+ " explicit secrets reset.");
	}

	static KeyStartupException signingKey(String reason) {
		return new KeyStartupException(reason, "Restore the collections '" + WrappedDek.COLLECTION + "' and '"
				+ EncryptedSigningKey.COLLECTION + "' from 1 database backup, or run an explicit secrets reset, which"
				+ " also deletes the signing key.");
	}

	/**
	 * The system data key decrypted the signing key just before, so the data keys are usually correct: an old copy of
	 * them could make the secrets of a tenant unreadable.
	 */
	static KeyStartupException jobMessageKeys(String reason) {
		return new KeyStartupException(reason, "Restore the collection '" + EncryptedJobMessageKey.COLLECTION
				+ "' from a database backup. Only if the collection '" + WrappedDek.COLLECTION
				+ "' was also replaced, restore '" + WrappedDek.COLLECTION + "', '" + EncryptedSigningKey.COLLECTION
				+ "' and '" + EncryptedJobMessageKey.COLLECTION + "' from the same backup. Without a backup, run an"
				+ " explicit secrets reset, which also deletes the key pairs of the job messages.");
	}

	public String action() {
		return action;
	}

}
