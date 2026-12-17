package io.opencelium.core.connector.shared;

import java.util.List;

/**
 * The rules of the field {@code proxy} of a connector, applied to the value as the JSON form of a body gives it. The
 * make and the change of the values examine the field with these rules only, so that a connector never has a proxy
 * that 1 of the 2 operations refuses. A value is a JSON object with {@code mode}: {@code inherit} and {@code none}
 * have no other field, and {@code own} has the proxy URL, and optionally the proxy username and the proxy password,
 * which needs the proxy username. Each method adds 1 error to the list for each field that breaks a rule, and then
 * gives {@code null}.
 * <p>
 * A change keeps the kept proxy password when it gives the same proxy URL and a proxy username without a proxy
 * password. With a new proxy URL and a proxy username, the change must give the proxy password again, also from the
 * owner. A proxy without a proxy username, {@code inherit} and {@code none} keep no proxy password.
 */
public final class ConnectorProxyRules {

	private ConnectorProxyRules() {
	}

	/**
	 * The connector proxy of a make. A JSON {@code null} or no field gives {@code inherit}.
	 *
	 * @param value  the JSON form of the field {@code proxy}; {@code null} for a JSON {@code null} or no field
	 * @param errors the list that receives the errors of a value that breaks a rule
	 * @return the connector proxy of the new connector; {@code null} when the value breaks a rule
	 */
	public static ProxyChange forMake(Object value, List<FieldError> errors) {
		throw new UnsupportedOperationException("ConnectorProxyRules.forMake is not implemented yet.");
	}

	/**
	 * The connector proxy of a change that gives the field {@code proxy}: the full connector proxy after the change,
	 * with the rule of the kept proxy password against the stored connector proxy.
	 *
	 * @param value  the JSON form of the field {@code proxy}
	 * @param stored the connector proxy before the change
	 * @param errors the list that receives the errors of a value that breaks a rule
	 * @return the connector proxy after the change; {@code null} when the value breaks a rule
	 */
	public static ProxyChange forChange(Object value, ConnectorProxy stored, List<FieldError> errors) {
		throw new UnsupportedOperationException("ConnectorProxyRules.forChange is not implemented yet.");
	}

	/**
	 * Whether a change sends the requests of the connector through another proxy than before: a change to
	 * {@code inherit} from another mode, a change to {@code own} from another mode, or another proxy URL of
	 * {@code own}, compared exactly. A new proxy username or proxy password at the same proxy URL, and a change to
	 * {@code none}, give no new proxy a request. A change of an OpenCelium user who is not the owner that sends the
	 * requests through another proxy must give each kept credential again.
	 *
	 * @param stored the connector proxy before the change
	 * @param after  the connector proxy after the change, as {@link #forChange} accepted it
	 * @return {@code true} when the requests go through another proxy after the change
	 */
	public static boolean sendsThroughAnotherProxy(ConnectorProxy stored, ProxyChange after) {
		throw new UnsupportedOperationException("ConnectorProxyRules.sendsThroughAnotherProxy is not implemented yet.");
	}

}
