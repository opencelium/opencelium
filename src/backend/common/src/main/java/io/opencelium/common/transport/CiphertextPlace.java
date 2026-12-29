package io.opencelium.common.transport;

/**
 * The encryption binds a secret to this text, so core and the engine must make the same one. 2 places never have the
 * same text: a connector key has no colon, so an item name with a colon does no harm.
 */
public record CiphertextPlace(String text) {

	public static CiphertextPlace ofItem(String connector, String item) {
		return new CiphertextPlace("item:" + connector + ":" + item);
	}

	public static CiphertextPlace ofProxyPassword(String connector) {
		return new CiphertextPlace("proxy-password:" + connector);
	}

	public static CiphertextPlace ofGlobalVariable(String name) {
		return new CiphertextPlace("global-variable:" + name);
	}

	public static CiphertextPlace ofGlobalProxyPassword() {
		return new CiphertextPlace("global-proxy-password");
	}

}
