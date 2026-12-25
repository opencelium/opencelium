package io.opencelium.common.transport;

/**
 * The place of 1 ciphertext in the data of a run: a protected item of a connector, or the proxy password of a connector.
 * Core encrypts a secret for its place, and the engine names the same place at the decryption. Thus a ciphertext that a
 * person moves to another place does not decrypt. 2 different places never have the same text.
 *
 * @param text the place as a text, a part of the associated data of the ciphertext; it holds no secret
 */
public record CiphertextPlace(String text) {

	/**
	 * @param connector the connector key
	 * @param item      the item name, which can have each character
	 * @return the place of the value of a protected item
	 */
	public static CiphertextPlace ofItem(String connector, String item) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @param connector the key of the connector that uses the proxy, also when it uses the global proxy
	 * @return the place of the proxy password in the data of the connector
	 */
	public static CiphertextPlace ofProxyPassword(String connector) {
		throw new UnsupportedOperationException();
	}

}
