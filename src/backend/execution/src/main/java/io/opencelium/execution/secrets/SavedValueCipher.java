package io.opencelium.execution.secrets;

public final class SavedValueCipher {

	private final String run;

	private final RunKey key;

	public SavedValueCipher(String run, RunKey key) {
		this.run = run;
		this.key = key;
	}

	/// A later version of the engine must decrypt this form too: a change of it needs a new format number of the working
	/// file.
	public byte[] encrypt(long step, byte[] value) {
		throw new UnsupportedOperationException();
	}

}
