package io.opencelium.execution.data;

/// A value that the run keeps, in the form for the working file. `loops` is the number of the LOOPs around the round
/// that keeps it. The text shows values of the run, so the caller must encrypt it before it goes to the disk.
public record SavedText(int loops, String text) {

	/// Without the text: a log line can show the text of a record.
	@Override
	public String toString() {
		return "SavedText[loops=" + loops + "]";
	}

}
