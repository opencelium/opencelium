package io.opencelium.core.workflow.template;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.convert.ValueConverter;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.workflow.shared.StoredDraft;
import io.opencelium.core.workflow.shared.UnchangedForm;

/// `description` and `layout` are `null` for a workflow template without one.
@Document(WorkflowTemplateDocument.COLLECTION)
// The index is declared here, so that core makes it in the database of each tenant.
@CompoundIndex(name = "tenantId_owner_nameKey_unique", def = "{ tenantId: 1, owner: 1, nameKey: 1 }", unique = true)
record WorkflowTemplateDocument(@Id String id, String tenantId, String owner, String name, String nameKey,
		@Nullable String description, List<StoredPlace> places,
		@ValueConverter(UnchangedForm.class) org.bson.Document nodes,
		@ValueConverter(UnchangedForm.class) List<org.bson.Document> order,
		@ValueConverter(UnchangedForm.class) org.bson.@Nullable Document layout, List<String> globalVariables,
		List<org.bson.Document> acl, long revision) implements TenantDocument {

	static final String COLLECTION = "workflow_templates";

	static final String ID = "_id";

	WorkflowTemplateDocument {
		places = places == null ? List.of() : List.copyOf(places);
		order = order == null ? List.of() : List.copyOf(order);
		globalVariables = globalVariables == null ? List.of() : List.copyOf(globalVariables);
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/// The fields next to the draft that can be large, in their stored form, for the size of the document.
	static org.bson.Document fieldsNextToTheDraft(List<StoredPlace> places, List<String> globalVariables) {
		List<org.bson.Document> storedPlaces = places.stream()
			.map(place -> new org.bson.Document("name", place.name()).append("invoker", place.invoker()))
			.toList();
		return new org.bson.Document("places", storedPlaces).append(StoredDraft.GLOBAL_VARIABLES, globalVariables);
	}

	AccessRule rule() {
		return StoredAclMapping.toRule(owner, acl);
	}

	TemplateContent content() {
		Map<String, @Nullable String> invokersByPlace = new LinkedHashMap<>();
		places.forEach(place -> invokersByPlace.put(place.name(), place.invoker()));
		return new TemplateContent(invokersByPlace, new StoredDraft(nodes, order, layout).toDraft());
	}

	/// Without the name, the places, the draft and the ACL entries: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WorkflowTemplateDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision="
				+ revision + "]";
	}

	record StoredPlace(String name, @Nullable String invoker) {

	}

}
