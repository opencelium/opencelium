package io.opencelium.core.workflow.template;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.TemplateDraftRules;
import io.opencelium.core.workflow.shared.StoredDraft;
import io.opencelium.core.workflow.shared.StoredKeys;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.store.WorkflowService;
import io.opencelium.execution.script.ScriptEngine;

@Service
class WorkflowTemplateService {

	private static final long FIRST_REVISION = 1;

	private final WorkflowTemplateRepository templates;

	private final WorkflowService workflows;

	private final UsableConnectors connectors;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final Optional<ScriptEngine> scriptEngine;

	WorkflowTemplateService(WorkflowTemplateRepository templates, WorkflowService workflows,
			UsableConnectors connectors, UsernameLookup users, ResourceAccess access,
			Optional<ScriptEngine> scriptEngine) {
		this.templates = templates;
		this.workflows = workflows;
		this.connectors = connectors;
		this.users = users;
		this.access = access;
		this.scriptEngine = scriptEngine;
	}

	TemplateMakeResult make(UserPrincipal sender, WorkflowBody body) {
		CheckResult fields = TemplateBodyRules.examine(body);
		if (!fields.errors().isEmpty()) {
			return new TemplateMakeResult.Invalid(fields.toResponse());
		}
		TemplateMakeRequest request = TemplateMakeRequest.of(body);
		Optional<Map<String, Object>> source = workflows.draftForView(sender, request.workflowKey());
		if (source.isEmpty()) {
			return new TemplateMakeResult.WorkflowNotFound();
		}
		Map<String, Object> draft = source.get();
		CheckResult check = TemplateDraftRules.examine(draft, scriptEngine);
		if (!check.errors().isEmpty()) {
			return new TemplateMakeResult.Invalid(check.toResponse());
		}
		ConnectorPlaces places = ConnectorPlaces.of(draft, request.placeNames());
		CheckResult unknown = TemplateBodyRules.examineConnectors(body, places.namesByConnectorKey().keySet());
		if (!unknown.errors().isEmpty()) {
			return new TemplateMakeResult.Invalid(unknown.toResponse());
		}
		TemplateContent content = new TemplateContent(invokersByPlace(sender, places), places.replaceKeysIn(draft));
		return keep(sender, request, content, check.globalVariables());
	}

	Optional<TemplateView> read(UserPrincipal reader, String key) {
		return templates.findWithAccessByKey(reader.userId(), key)
			.filter(template -> access.require(reader.userId(), template.rule(), AccessLevel.VIEW).isPresent())
			.map(template -> viewOf(template, usernameOf(template.owner())));
	}

	private Map<String, @Nullable String> invokersByPlace(UserPrincipal sender, ConnectorPlaces places) {
		Set<String> keys = places.namesByConnectorKey().keySet();
		Map<String, String> invokerNames = connectors.invokerNamesWithView(sender, keys);
		Map<String, @Nullable String> invokers = new LinkedHashMap<>();
		places.namesByConnectorKey().forEach((key, place) -> invokers.put(place, invokerNames.get(key)));
		return invokers;
	}

	private TemplateMakeResult keep(UserPrincipal owner, TemplateMakeRequest request, TemplateContent content,
			List<String> globalVariables) {
		if (content.isTooLargeForAFile(request.name(), request.description())) {
			return new TemplateMakeResult.TooLarge();
		}
		StoredDraft draft = StoredDraft.of(content.draft());
		if (!draft.fitsIntoADocument(globalVariables)) {
			return new TemplateMakeResult.TooLarge();
		}
		// Before the write: the sender can be deleted while the body arrives, and the workflow template would then
		// have no owner.
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		List<WorkflowTemplateDocument.StoredPlace> places = content.invokersByPlace()
			.entrySet()
			.stream()
			.map(place -> new WorkflowTemplateDocument.StoredPlace(place.getKey(), place.getValue()))
			.toList();
		WorkflowTemplateDocument template = new WorkflowTemplateDocument(StoredKeys.newKey(), owner.tenantId().value(),
				owner.userId(), request.name(), StoredKeys.nameKeyOf(request.name()), request.description(), places,
				draft.nodes(), draft.order(), draft.layout(), globalVariables, List.of(), FIRST_REVISION);
		try {
			templates.insert(template);
		}
		catch (DuplicateKeyException inUse) {
			return new TemplateMakeResult.NameInUse();
		}
		return new TemplateMakeResult.Made(viewOf(template, username));
	}

	private static TemplateView viewOf(WorkflowTemplateDocument template, @Nullable String owner) {
		return new TemplateView(template.id(), template.name(), template.description(), owner, template.content(),
				template.globalVariables(), template.revision());
	}

	private @Nullable String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

}
