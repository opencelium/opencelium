package io.opencelium.core.settings;

/**
 * A change with settings of more than 1 owner. The message names no setting key and no value: a value can be a
 * credential.
 */
final class MixedOwnersException extends RuntimeException {

	MixedOwnersException() {
		super("The change of the settings has settings of the installation and settings of the tenant.");
	}

}
