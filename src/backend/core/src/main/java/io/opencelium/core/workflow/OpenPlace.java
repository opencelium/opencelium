package io.opencelium.core.workflow;

public record OpenPlace(String alias, String path, String cause, String message, String repair) {

	/// An HTTP client compares the code of a warning and of an error of a run, so it must not change.
	public static final String CODE = "stop-script";

}
