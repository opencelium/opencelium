package io.opencelium.common.transport;

/**
 * The place of 1 ciphertext in the data of a run: a protected item of a connector, the proxy password of a connector, a
 * secret global variable, or the password of the global proxy. Core encrypts a secret for its place, and the engine names
 * the same place at the decryption. Thus a ciphertext that a person moves to another place does not decrypt.
 * <p>
 * 2 different places never have the same text. Each kind of place has its own text before the first colon. A connector key
 * has no colon, so the second colon of an item ends the connector key, also when the item name has more colons.
 *
 * @param text the place as a text, a part of the associated data of the ciphertext; it holds no secret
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
