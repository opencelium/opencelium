package io.opencelium.core.workflow.store;

import java.util.List;
import java.util.Locale;

import org.springframework.data.annotation.Id;
import org.springframework.data.convert.ValueConverter;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * A workflow of 1 tenant, a tenant document. The components {@code owner} and {@code acl} have the names of the stored
 * form of the access control, which its query condition uses. The 3 parts of the draft are fields of the document
 * itself, and not of an object in it, so that the draft adds no level to the levels that the database permits.
 *
 * @param id              the workflow key: a random value that is unique in the tenant, does not change and gives no access
 * @param owner           the ID of the OpenCelium user who owns the workflow: the one who made it, or the new owner after a
 *                        move from a deleted OpenCelium user
 * @param name            the workflow name
 * @param nameKey         the workflow name in lower case, the form in which the workflow names of 1 owner differ
 * @param description     the description, or {@code null}
 * @param settings        the choices of the settings; without a choice also for a stored workflow without this field, which
 *                        gets it at its next save
 * @param nodes           the nodes by alias, in the form of {@link StoredDraft}
 * @param order           the entries of the order, in the form of {@link StoredDraft}
 * @param layout          the drawing data by alias, in the form of {@link StoredDraft}; {@code null} for a draft without a
 *                        layout
 * @param globalVariables the names of the global variables that the nodes name, each 1 time; each save writes them with
 *                        the nodes. Empty also for a stored workflow without this field, which gets it at its next save
 * @param acl             the ACL entries; none while only the owner has access
 * @param revision        the revision number: 1 at the make, and 1 more at each change
 */
@Document(WorkflowDocument.COLLECTION)
record WorkflowDocument(@Id String id, String tenantId, String owner, String name, String nameKey, String description,
		StoredSettings settings, @ValueConverter(UnchangedForm.class) org.bson.Document nodes,
		@ValueConverter(UnchangedForm.class) List<org.bson.Document> order,
		@ValueConverter(UnchangedForm.class) org.bson.Document layout, List<String> globalVariables,
		List<org.bson.Document> acl, long revision) implements TenantDocument {

	static final String COLLECTION = "workflows";

	static final String ID = "_id";

	static final String OWNER = StoredAclForm.OWNER;

	static final String NAME = "name";

	static final String NAME_KEY = "nameKey";

	static final String DESCRIPTION = "description";

	static final String SETTINGS = "settings";

	static final String NODES = "nodes";

	static final String ORDER = "order";

	static final String LAYOUT = "layout";

	static final String GLOBAL_VARIABLES = "globalVariables";

	static final String ACL = StoredAclForm.ACL;

	static final String REVISION = "revision";

	WorkflowDocument {
		settings = settings == null ? StoredSettings.NO_CHOICE : settings;
		globalVariables = globalVariables == null ? List.of() : List.copyOf(globalVariables);
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/**
	 * @param name a workflow name
	 * @return the name key of the workflow name: the name in lower case without a locale
	 */
	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/** @return the draft of the workflow in its stored form */
	StoredDraft draft() {
		return new StoredDraft(nodes, order, layout);
	}

	/**
	 * @param fields             the fields of the body of a change, for the name, the description and the settings
	 * @param newDraft           the draft of the same body in its stored form
	 * @param newGlobalVariables the names of the global variables that the nodes of the same body name
	 * @return the workflow after the change, with the next revision number; the workflow key, the tenant, the owner and
	 *         the ACL entries stay
	 */
	WorkflowDocument changedTo(WorkflowFields fields, StoredDraft newDraft, List<String> newGlobalVariables) {
		return new WorkflowDocument(id, tenantId, owner, fields.name(), nameKeyOf(fields.name()), fields.description(),
				StoredSettings.of(fields.settings()), newDraft.nodes(), newDraft.order(), newDraft.layout(),
				newGlobalVariables, acl, revision + 1);
	}

	/**
	 * Without the name, the description, the settings, the draft, the names of the global variables and the ACL entries: a
	 * log line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "WorkflowDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision=" + revision
				+ "]";
	}

}
