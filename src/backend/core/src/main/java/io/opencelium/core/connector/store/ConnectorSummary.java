package io.opencelium.core.connector.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.connector.shared.TestResult;

/**
 * The fields of a stored connector that the list shows: a read of these few fields gives them, so that the values of
 * the connector, which hold the addresses of an external system and the secret IDs, stay in the database. The owner
 * and the ACL entries are there for the access level of the reader, and the name key is there for the order. The text
 * of the value shows no connector name or description, because a log line can show it.
 *
 * @param key                   the connector key
 * @param name                  the connector name
 * @param nameKey               the connector name in lower case, the form that gives the order of the list
 * @param description           the description, or {@code null} when the connector has none
 * @param invoker               the invoker key
 * @param rule                  the ID of the owner of the connector and the ACL entries of the connector
 * @param test                  the stored result of the last test of the connector; {@link TestResult#NOT_TESTED} for a
 *                              connector without a test result
 * @param testedInvokerRevision the revision number of the invoker at the start of the last test, which tells whether
 *                              the stored result still holds; {@code null} for a connector without a test result
 */
record ConnectorSummary(String key, String name, String nameKey, String description, String invoker,
		AccessRule rule, TestResult test, Long testedInvokerRevision) {

	/** @return the names of the stored fields that {@link #of} reads */
	static String[] fields() {
		return new String[] { ConnectorDocument.NAME, ConnectorDocument.NAME_KEY, ConnectorDocument.DESCRIPTION,
				ConnectorDocument.INVOKER, ConnectorDocument.OWNER, ConnectorDocument.ACL, ConnectorDocument.TEST };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back, and the connector
	 *               key
	 * @return the summary of the connector; a connector without a stored list of ACL entries has no ACL entry
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says, or
	 *                               when the stored result of a test has a status or a reason that core does not know
	 */
	static ConnectorSummary of(Document fields) {
		return new ConnectorSummary(fields.getString(ConnectorDocument.ID), fields.getString(ConnectorDocument.NAME),
				fields.getString(ConnectorDocument.NAME_KEY), fields.getString(ConnectorDocument.DESCRIPTION),
				fields.getString(ConnectorDocument.INVOKER),
				StoredAclMapping.toRule(fields.getString(ConnectorDocument.OWNER),
						fields.getList(ConnectorDocument.ACL, Document.class, List.of())),
				ConnectorDocument.StoredTest.resultOf(fields.get(ConnectorDocument.TEST)),
				ConnectorDocument.StoredTest.invokerRevisionOf(fields.get(ConnectorDocument.TEST)));
	}

	@Override
	public String toString() {
		return "ConnectorSummary[key=" + key + ", invoker=" + invoker + "]";
	}

}
