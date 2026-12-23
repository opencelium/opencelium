package io.opencelium.core.variables.store;

import java.util.ArrayList;
import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

/**
 * The fields of a stored global variable that the check of a workflow needs. A read of these fields leaves the
 * description and the addresses in the database, and also the value when no path of a reference goes into it.
 *
 * @param name        the name
 * @param rule        the owner and the ACL entries
 * @param workflows   the workflow keys of the workflow limit; {@code null} when each workflow can use the global variable
 * @param secret      {@code true} for a secret global variable
 * @param storedValue the value in the stored form of a JSON value; {@code null} for a JSON {@code null}, for a secret
 *                    global variable, and for a read without the values
 */
record GlobalVariableSummary(String name, AccessRule rule, List<String> workflows, boolean secret,
		Object storedValue) {

	/**
	 * @param withValue {@code true} for a read that also gives the value
	 * @return the names of the stored fields that {@link #of} reads
	 */
	static String[] fields(boolean withValue) {
		List<String> fields = new ArrayList<>(List.of(StoredAclMapping.fields()));
		fields.add(GlobalVariableDocument.NAME);
		fields.add(GlobalVariableDocument.WORKFLOWS);
		fields.add(GlobalVariableDocument.SECRET_ID);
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
		return new GlobalVariableSummary(fields.getString(GlobalVariableDocument.NAME), StoredAclMapping.toRule(fields),
				fields.getList(GlobalVariableDocument.WORKFLOWS, String.class),
				fields.getString(GlobalVariableDocument.SECRET_ID) != null, fields.get(GlobalVariableDocument.VALUE));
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
	 * Without the name, the value, the owner, the ACL entries and the workflow limit: a log line can show the text of a
	 * record.
	 */
	@Override
	public String toString() {
		return "GlobalVariableSummary[secret=" + secret + "]";
	}

}
