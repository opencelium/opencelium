package io.opencelium.core.workflow.store;

import java.util.List;
import java.util.Locale;

import org.springframework.data.annotation.Id;
import org.springframework.data.convert.ValueConverter;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * The component names are the names of the stored fields, and the queries of the access control use {@code owner} and
 * {@code acl}. The 3 parts of the draft have no object around them: it would be 1 more level, and a draft can already
 * have all levels that the database permits.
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

	/** A stored workflow that is older than a field gives {@code null} for it. */
	WorkflowDocument {
		settings = settings == null ? StoredSettings.NO_CHOICE : settings;
		globalVariables = globalVariables == null ? List.of() : List.copyOf(globalVariables);
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/**
	 * The database keeps the result, and the unique index compares it: another rule here needs a change of each stored
	 * workflow.
	 */
	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	StoredDraft draft() {
		return new StoredDraft(nodes, order, layout);
	}

	WorkflowDocument changedTo(WorkflowFields fields, StoredDraft newDraft, List<String> newGlobalVariables) {
		return new WorkflowDocument(id, tenantId, owner, fields.name(), nameKeyOf(fields.name()), fields.description(),
				StoredSettings.of(fields.settings()), newDraft.nodes(), newDraft.order(), newDraft.layout(),
				newGlobalVariables, acl, revision + 1);
	}

	/** Without the name, the draft and the ACL entries: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision=" + revision
				+ "]";
	}

}
