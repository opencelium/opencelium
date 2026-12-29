package io.opencelium.core.settings;

final class MixedOwnersException extends RuntimeException {

	MixedOwnersException() {
		super("The change of the settings has settings of the installation and settings of the tenant.");
	}

}
