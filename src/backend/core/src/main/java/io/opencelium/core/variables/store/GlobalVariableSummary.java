package io.opencelium.core.variables.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.bson.Document;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.StoredAclMapping;

record GlobalVariableSummary(String name, AccessRule rule, List<String> workflows, SecretReference secret,
		List<String> addresses, Object storedValue, String valueId) {

	static String[] fields(boolean withValue) {
		List<String> fields = new ArrayList<>(List.of(StoredAclMapping.fields()));
		fields.add(GlobalVariableDocument.TENANT_ID);
		fields.add(GlobalVariableDocument.NAME);
		fields.add(GlobalVariableDocument.WORKFLOWS);
		fields.add(GlobalVariableDocument.SECRET_ID);
		fields.add(GlobalVariableDocument.ADDRESSES);
		fields.add(GlobalVariableDocument.VALUE_ID);
		if (withValue) {
			fields.add(GlobalVariableDocument.VALUE);
		}
		return fields.toArray(String[]::new);
	}

	static GlobalVariableSummary of(Document fields) {
		String secretId = fields.getString(GlobalVariableDocument.SECRET_ID);
		return new GlobalVariableSummary(fields.getString(GlobalVariableDocument.NAME), StoredAclMapping.toRule(fields),
				fields.getList(GlobalVariableDocument.WORKFLOWS, String.class),
				secretId == null ? null
						: new SecretReference(TenantId.of(fields.getString(GlobalVariableDocument.TENANT_ID)), secretId),
				fields.getList(GlobalVariableDocument.ADDRESSES, String.class, List.of()),
				fields.get(GlobalVariableDocument.VALUE), valueIdOf(fields));
	}

	/** Empty for a stored global variable that is older than the field. */
	static String valueIdOf(Document fields) {
		return Objects.requireNonNullElse(fields.getString(GlobalVariableDocument.VALUE_ID), "");
	}

	static boolean canUse(Optional<AccessLevel> level) {
		return level.filter(found -> found.contains(AccessLevel.EXECUTE)).isPresent();
	}

	boolean hasWorkflowLimit() {
		return workflows != null;
	}

	/** {@code null} is a workflow that has no key yet, which is in no workflow limit. */
	boolean permits(String workflowKey) {
		return !hasWorkflowLimit() || workflowKey != null && workflows.contains(workflowKey);
	}

	/** Without the name, the value and the secret reference: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "GlobalVariableSummary[secret=" + (secret != null) + "]";
	}

}
