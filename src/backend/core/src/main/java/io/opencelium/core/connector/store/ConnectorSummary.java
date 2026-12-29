package io.opencelium.core.connector.store;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.connector.shared.TestResult;

record ConnectorSummary(String key, String name, String nameKey, String description, String invoker,
		AccessRule rule, TestResult test, Long testedInvokerRevision) {

	static String[] fields() {
		return new String[] { ConnectorDocument.NAME, ConnectorDocument.NAME_KEY, ConnectorDocument.DESCRIPTION,
				ConnectorDocument.INVOKER, ConnectorDocument.OWNER, ConnectorDocument.ACL, ConnectorDocument.TEST };
	}

	static ConnectorSummary of(Document fields) {
		return new ConnectorSummary(fields.getString(ConnectorDocument.ID), fields.getString(ConnectorDocument.NAME),
				fields.getString(ConnectorDocument.NAME_KEY), fields.getString(ConnectorDocument.DESCRIPTION),
				fields.getString(ConnectorDocument.INVOKER),
				StoredAclMapping.toRule(fields.getString(ConnectorDocument.OWNER),
						fields.getList(ConnectorDocument.ACL, Document.class, List.of())),
				ConnectorDocument.StoredTest.resultOf(fields.get(ConnectorDocument.TEST)),
				ConnectorDocument.StoredTest.invokerRevisionOf(fields.get(ConnectorDocument.TEST)));
	}

	/** Without the name and the description: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorSummary[key=" + key + ", invoker=" + invoker + "]";
	}

}
