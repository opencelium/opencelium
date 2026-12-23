package io.opencelium.core.workflow.store;

import org.bson.Document;

/**
 * The fields of a stored workflow that the list needs: a read of these few fields gives them, so that the nodes, the
 * order and the layout stay in the database. The name key is there for the order of the list. The text of the value
 * shows no workflow name and no description, because a log line can show it.
 *
 * @param key         the workflow key
 * @param name        the workflow name
 * @param nameKey     the workflow name in lower case, the form that gives the order of the list
 * @param description the description, or {@code null}
 * @param owner       the ID of the OpenCelium user who owns the workflow
 */
record WorkflowSummary(String key, String name, String nameKey, String description, String owner) {

	/** @return the names of the stored fields that {@link #of} reads */
	static String[] fields() {
		return new String[] { WorkflowDocument.NAME, WorkflowDocument.NAME_KEY, WorkflowDocument.DESCRIPTION,
				WorkflowDocument.OWNER };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back, and the workflow
	 *               key
	 */
	static WorkflowSummary of(Document fields) {
		return new WorkflowSummary(fields.getString(WorkflowDocument.ID), fields.getString(WorkflowDocument.NAME),
				fields.getString(WorkflowDocument.NAME_KEY), fields.getString(WorkflowDocument.DESCRIPTION),
				fields.getString(WorkflowDocument.OWNER));
	}

	@Override
	public String toString() {
		return "WorkflowSummary[key=" + key + "]";
	}

}
