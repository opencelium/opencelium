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
import io.opencelium.core.workflow.rules.PlaceConnectors;
import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.TemplateDraftRules;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.rules.TypedCredentialRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.StoredDraft;
import io.opencelium.core.workflow.shared.StoredKeys;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.store.MakeResult;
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
		return switch (examine(sender, body, TemplateBodyRules.examine(body))) {
			case TemplateRefusal refusal -> refusal;
			case TemplateExamination.Passed passed -> keep(sender, passed.file(), passed.globalVariables());
		};
	}

	TemplateUploadResult upload(UserPrincipal sender, WorkflowBody body) {
		// Before each other rule: a later form of the file can have other fields.
		if (!TemplateFile.hasKnownFormat(body)) {
			return new TemplateUploadResult.UnknownFormat();
		}
		return switch (examineFile(body)) {
			case TemplateRefusal refusal -> refusal;
			case TemplateExamination.Passed passed -> keep(sender, passed.file(), passed.globalVariables());
		};
	}

	/// Keeps nothing and needs no role: the sender can read the same values in the workflow.
	TemplateDownloadResult downloadDirectly(UserPrincipal sender, WorkflowBody body) {
		return switch (examine(sender, body, TemplateBodyRules.examineDownload(body))) {
			case TemplateRefusal refusal -> refusal;
			case TemplateExamination.Passed passed -> withAcceptedWarnings(body, passed.file());
		};
	}

	/// Empty for an unknown template key and without access.
	Optional<TemplateFile> file(UserPrincipal reader, String key) {
		return findWithView(reader, key)
			.map(template -> new TemplateFile(template.name(), template.description(), template.content()));
	}

	Optional<TemplateView> read(UserPrincipal reader, String key) {
		return findWithView(reader, key).map(template -> viewOf(template, usernameOf(template.owner())));
	}

	/// Empty for an unknown template key and without access.
	Optional<MakeResult> use(UserPrincipal sender, String key, WorkflowBody body) {
		return findWithView(sender, key).map(template -> makeWorkflow(sender, template, body));
	}

	private TemplateExamination examine(UserPrincipal sender, WorkflowBody body, CheckResult fields) {
		if (!fields.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(fields.toResponse());
		}
		TemplateMakeRequest request = TemplateMakeRequest.of(body);
		Optional<Map<String, Object>> source = workflows.draftForView(sender, request.workflowKey());
		if (source.isEmpty()) {
			return new TemplateRefusal.WorkflowNotFound();
		}
		Map<String, Object> draft = source.get();
		CheckResult check = TemplateDraftRules.examine(draft, scriptEngine);
		if (!check.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(check.toResponse());
		}
		ConnectorPlaces places = ConnectorPlaces.of(draft, request.placeNames());
		CheckResult unknown = TemplateBodyRules.examineConnectors(body, places.namesByConnectorKey().keySet());
		if (!unknown.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(unknown.toResponse());
		}
		TemplateContent content = new TemplateContent(invokersByPlace(sender, places), places.replaceKeysIn(draft));
		return passed(new TemplateFile(request.name(), request.description(), content), check.globalVariables());
	}

	private TemplateExamination examineFile(WorkflowBody body) {
		CheckResult check = TemplateFileRules.examine(body, scriptEngine);
		if (!check.errors().isEmpty()) {
			return new TemplateRefusal.Invalid(check.toResponse());
		}
		return passed(TemplateFile.of(body), check.globalVariables());
	}

	private static TemplateExamination passed(TemplateFile file, List<String> globalVariables) {
		return file.isTooLarge() ? new TemplateRefusal.TooLarge()
				: new TemplateExamination.Passed(file, globalVariables);
	}

	private TemplateDownloadResult withAcceptedWarnings(WorkflowBody body, TemplateFile file) {
		if (!Boolean.TRUE.equals(body.fields().get(TemplateBodyRules.ACCEPT_WARNINGS))) {
			CheckResult search = TypedCredentialRules.warningsOf(file.content().draft());
			if (!search.warnings().isEmpty()) {
				return new TemplateDownloadResult.PossibleCredential(search.toResponse());
			}
		}
		return new TemplateDownloadResult.Downloaded(file);
	}

	private Optional<WorkflowTemplateDocument> findWithView(UserPrincipal user, String key) {
		return templates.findWithAccessByKey(user.userId(), key)
			.filter(template -> access.require(user.userId(), template.rule(), AccessLevel.VIEW).isPresent());
	}

	private MakeResult makeWorkflow(UserPrincipal sender, WorkflowTemplateDocument template, WorkflowBody body) {
		TemplateContent content = template.content();
		CheckResult check = PlaceConnectors.examine(body, content.invokersByPlace().keySet(),
				keys -> connectors.keysWithExecute(sender, keys));
		if (check.errors().isEmpty()) {
			check = TemplateBodyRules.examineUse(body);
		}
		if (!check.errors().isEmpty()) {
			return new MakeResult.Invalid(check);
		}
		Map<String, Object> fields = body.fields();
		Map<?, ?> keysByPlace = fields.get(TemplateBodyRules.CONNECTORS) instanceof Map<?, ?> given ? given : Map.of();
		Object description = fields.get(WorkflowRules.DESCRIPTION);
		Map<String, Object> workflow = new LinkedHashMap<>();
		workflow.put(WorkflowRules.NAME, fields.get(WorkflowRules.NAME));
		workflow.put(WorkflowRules.DESCRIPTION, description != null ? description : template.description());
		workflow.put(WorkflowRules.DRAFT, ConnectorPlaces.replaceConnectorsIn(content.draft(), keysByPlace));
		return workflows.makeFromTemplate(sender, new WorkflowBody(workflow));
	}

	private Map<String, @Nullable String> invokersByPlace(UserPrincipal sender, ConnectorPlaces places) {
		Set<String> keys = places.namesByConnectorKey().keySet();
		Map<String, String> invokerNames = connectors.invokerNamesWithView(sender, keys);
		Map<String, @Nullable String> invokers = new LinkedHashMap<>();
		places.namesByConnectorKey().forEach((key, place) -> invokers.put(place, invokerNames.get(key)));
		return invokers;
	}

	private TemplateMakeResult keep(UserPrincipal owner, TemplateFile file, List<String> globalVariables) {
		StoredDraft draft = StoredDraft.of(file.content().draft());
		List<WorkflowTemplateDocument.StoredPlace> places = file.content()
			.invokersByPlace()
			.entrySet()
			.stream()
			.map(place -> new WorkflowTemplateDocument.StoredPlace(place.getKey(), place.getValue()))
			.toList();
		// A template file can bring thousands of places, so they count for the size of the document too.
		if (!draft.fitsIntoADocument(WorkflowTemplateDocument.fieldsNextToTheDraft(places, globalVariables))) {
			return new TemplateRefusal.TooLarge();
		}
		// Before the write: the sender can be deleted while the body arrives, and the workflow template would then
		// have no owner.
		String username = usernameOf(owner.userId());
		if (username == null) {
			throw new IllegalStateException("The owner of the make is no user of the current tenant.");
		}
		WorkflowTemplateDocument template = new WorkflowTemplateDocument(StoredKeys.newKey(), owner.tenantId().value(),
				owner.userId(), file.name(), StoredKeys.nameKeyOf(file.name()), file.description(), places,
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
		TemplateContent content = template.content();
		List<CheckResponse.Entry> warnings = TypedCredentialRules.warningsOf(content.draft()).toResponse().warnings();
		return new TemplateView(template.id(), template.name(), template.description(), owner, content,
				template.globalVariables(), warnings, template.revision());
	}

	private @Nullable String usernameOf(String userId) {
		return users.usernamesOf(Set.of(userId)).get(userId);
	}

}
