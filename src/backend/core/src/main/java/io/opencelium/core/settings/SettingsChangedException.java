package io.opencelium.core.settings;

final class SettingsChangedException extends RuntimeException {

	SettingsChangedException() {
		super("Another change of the same list setting was saved during this change, so this change did not apply.");
	}

}
