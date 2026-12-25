package io.opencelium.core.variables.store;

import java.util.ArrayList;
import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The fields of a stored global variable that the check of a workflow and a run need. A read of these fields leaves the
 * description in the database, and also the value when no path of a reference goes into it.
 *
 * @param name        the name
 * @param rule        the owner and the ACL entries
 * @param workflows   the workflow keys of the workflow limit; {@code null} when each workflow can use the global variable
 * @param secret      the secret reference of the value of a secret global variable; {@code null} for one that is not secret
 * @param addresses   the addresses that a request can send the secret to, each as {@code scheme://host:port}; empty for
 *                    a global variable that is not secret
 * @param storedValue the value in the stored form of a JSON value; {@code null} for a JSON {@code null}, for a secret
 *                    global variable, and for a read without the values
 */
record GlobalVariableSummary(String name, AccessRule rule, List<String> workflows, SecretReference secret,
		List<String> addresses, Object storedValue) {

	/**
	 * @param withValue {@code true} for a read that also gives the value
	 * @return the names of the stored fields that {@link #of} reads
	 */
	static String[] fields(boolean withValue) {
		List<String> fields = new ArrayList<>(List.of(StoredAclMapping.fields()));
		fields.add(GlobalVariableDocument.TENANT_ID);
		fields.add(GlobalVariableDocument.NAME);
		fields.add(GlobalVariableDocument.WORKFLOWS);
		fields.add(GlobalVariableDocument.SECRET_ID);
		fields.add(GlobalVariableDocument.ADDRESSES);
		if (withValue) {
			fields.add(GlobalVariableDocument.VALUE);
		}
		return fields.toArray(String[]::new);
	}

	/**
	 * @param fields a document with the fields of {@link #fields} as the database gives them back
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	static GlobalVariableSummary of(Document fields) {
		String secretId = fields.getString(GlobalVariableDocument.SECRET_ID);
		return new GlobalVariableSummary(fields.getString(GlobalVariableDocument.NAME), StoredAclMapping.toRule(fields),
				fields.getList(GlobalVariableDocument.WORKFLOWS, String.class),
				secretId == null ? null
						: new SecretReference(TenantId.of(fields.getString(GlobalVariableDocument.TENANT_ID)), secretId),
				fields.getList(GlobalVariableDocument.ADDRESSES, String.class, List.of()),
				fields.get(GlobalVariableDocument.VALUE));
	}

	/**
	 * @param workflowKey the key of a workflow; {@code null} for a workflow that has no key yet, which is in no workflow
	 *                    limit
	 * @return {@code true} when the workflow can use the global variable: it has no workflow limit, or the workflow limit
	 *         has the workflow key
	 */
	boolean permits(String workflowKey) {
		return workflows == null || workflowKey != null && workflows.contains(workflowKey);
	}

	/**
	 * Without the name, the value, the owner, the ACL entries, the workflow limit, the secret reference and the addresses: a
	 * log line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "GlobalVariableSummary[secret=" + (secret != null) + "]";
	}

}
