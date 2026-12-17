package io.opencelium.core.connector.shared;

import io.opencelium.core.proxy.ProxyMode;

/**
 * The field {@code proxy} of a make or of a change after the rules of the field accepted it: the full connector proxy
 * after the operation.
 * <p>
 * The text of the value shows only the mode and whether the kept proxy password stays, because a log line can show
 * the text of a record, and the new proxy password is a secret.
 *
 * @param mode         the mode of the connector proxy
 * @param url          the proxy URL for the mode {@code own}; {@code null} for the other modes
 * @param username     the proxy username; {@code null} when the proxy has none
 * @param newPassword  the new proxy password of the body; {@code null} when the body gives none
 * @param keepPassword {@code true} when the kept proxy password stays the proxy password of the connector
 */
public record ProxyChange(ProxyMode mode, String url, String username, String newPassword, boolean keepPassword) {

	/** Without the proxy URL, the proxy username and the new proxy password. */
	@Override
	public String toString() {
		return "ProxyChange[mode=" + mode + ", keepPassword=" + keepPassword + "]";
	}

}
