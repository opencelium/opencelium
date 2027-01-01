package io.opencelium.execution.data;

final class SavedResult {

	private SavedResult() {
	}

	/// The result is readable in this text, so the caller must encrypt it before it goes to the disk.
	static String textOf(KeptResult result) {
		throw new UnsupportedOperationException();
	}

}
