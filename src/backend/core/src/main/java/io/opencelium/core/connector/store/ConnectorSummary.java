package io.opencelium.core.connector.store;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.store.ConnectorDocument.StoredTest;

record ConnectorSummary(String key, String name, String nameKey, String description, String invoker,
		AccessRule rule, List<String> globalVariables, @Nullable StoredTest test) {

	static String[] fields() {
		return new String[] { ConnectorDocument.NAME, ConnectorDocument.NAME_KEY, ConnectorDocument.DESCRIPTION,
				ConnectorDocument.INVOKER, ConnectorDocument.OWNER, ConnectorDocument.ACL,
				ConnectorDocument.GLOBAL_VARIABLES, ConnectorDocument.TEST };
	}

	static ConnectorSummary of(Document fields) {
		return new ConnectorSummary(fields.getString(ConnectorDocument.ID), fields.getString(ConnectorDocument.NAME),
				fields.getString(ConnectorDocument.NAME_KEY), fields.getString(ConnectorDocument.DESCRIPTION),
				fields.getString(ConnectorDocument.INVOKER),
				StoredAclMapping.toRule(fields.getString(ConnectorDocument.OWNER),
						fields.getList(ConnectorDocument.ACL, Document.class, List.of())),
				fields.getList(ConnectorDocument.GLOBAL_VARIABLES, String.class, List.of()), StoredTest.of(fields));
	}

	/** {@code valueIds} can have the value IDs of all connectors of a list. */
	TestResult resultFor(@Nullable Long invokerRevision, Map<String, String> valueIds) {
		if (test == null) {
			return TestResult.NOT_TESTED;
		}
		Map<String, String> ofThisConnector = new HashMap<>();
		globalVariables.forEach(name -> ofThisConnector.put(name, valueIds.get(name)));
		return test.resultFor(invokerRevision, ofThisConnector);
	}

	/** Without the name and the description: a log line can show this text. */
	@Override
	public String toString() {
		return "ConnectorSummary[key=" + key + ", invoker=" + invoker + "]";
	}

}
