package io.opencelium.core.variables.store;

/**
 * Core still sends another list of the global variables to the same OpenCelium user, and the place of the user did not get
 * free in time. Core read no global variable, so the same request can succeed later.
 */
final class ListBusyException extends RuntimeException {

	ListBusyException() {
		super("The place for a list of the global variables did not get free in time.");
	}

}
