package io.opencelium.core.settings;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.authz.InstallationAdmin;
import io.opencelium.core.authz.InstallationOrTenantAdminOnly;
import io.opencelium.core.authz.StoredTenantAdmin;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.settings.SettingsService.SettingTemplate;
import io.opencelium.core.settings.SettingsService.SettingValue;

/** Not final, and no endpoint method is: the method security puts a proxy around the class. */
@RestController
@InstallationOrTenantAdminOnly
@Tag(name = "Settings", description = "The runtime settings of the installation and of the current tenant, in setting"
		+ " groups. A setting group is the part of a setting key before its dot, for example broker for broker.port."
		+ " Each feature declares its own settings and their owner, so the OpenAPI document gives the bodies in a"
		+ " general form. The owner of a setting is the installation, which needs the permission rule installation"
		+ " admin, or the current tenant, which needs the permission rule tenant admin.")
class SettingsController {

	static final String PATH = ApiPath.PREFIX + "/settings";

	static final String TEMPLATES_PATH = PATH + "/templates";

	static final String MERGE_PATCH_JSON = "application/merge-patch+json";

	/** Also the only limit for the number of items of a list setting without an upper bound. */
	static final int MAX_BODY_BYTES = 64 * 1024;

	private static final String STORED_SENDER = " A sender that the database does not hold any more, for example because"
			+ " the OpenCelium user was deleted after its login, gets the answer to a request without a valid token. A"
			+ " sender that is locked, or that has no role ADMIN in the database, gets 403 with the error"
			+ " access-denied.";

	private static final TypeReference<Map<String, Object>> CHANGES = new TypeReference<>() {
	};

	private final SettingsService settings;

	private final JsonMapper jsonMapper;

	private final InstallationAdmin installationAdmin;

	private final StoredTenantAdmin tenantAdmin;

	SettingsController(SettingsService settings, JsonMapper jsonMapper, InstallationAdmin installationAdmin,
			StoredTenantAdmin tenantAdmin) {
		this.settings = settings;
		this.jsonMapper = jsonMapper;
		this.installationAdmin = installationAdmin;
		this.tenantAdmin = tenantAdmin;
	}

	@GetMapping(PATH)
	@Operation(summary = "Read the settings",
			description = "Gives 1 field for each setting group. Its value is 1 JSON object with the name and the value"
					+ " of each setting of the group, for example {\"broker\": {\"port\": 5672}}. A setting without a"
					+ " value has null. A secret setting with a secret shows " + SettingsService.MASK + " instead of"
					+ " its value. The response has the installation settings when the OpenCelium user passes the"
					+ " permission rule installation admin, and the settings of the current tenant when the user passes"
					+ " the permission rule tenant admin." + STORED_SENDER)
	@ApiResponse(responseCode = "200", description = "The settings, by setting group.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = SettingGroups.class)))
	public ResponseEntity<Map<String, Map<String, Object>>> read(@Parameter(hidden = true) Authentication sender) {
		return ResponseEntity.ok(groupsOf(settings.read(ownersOf(sender))));
	}

	@GetMapping(TEMPLATES_PATH)
	@Operation(summary = "Read the templates of the list settings",
			description = "Gives 1 template of each list setting, in the setting groups of a read. A template has"
					+ " max-items, the maximum number of items of the list or null when the list has no maximum, and"
					+ " fields, 1 item of the list. A change with more items gets invalid-value. Each field of the item"
					+ " is 1 JSON object with the default and the example of the field, for example {\"ldap\":"
					+ " {\"directories\": {\"max-items\": 5, \"fields\": {\"plain-ldap\": {\"default\": false,"
					+ " \"example\": false}}}}}. A setting that is not a list setting, a setting group without a"
					+ " list setting, and a setting of an owner whose permission rule the OpenCelium user does not"
					+ " pass, is not in the response." + STORED_SENDER)
	@ApiResponse(responseCode = "200", description = "The templates, by setting group.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = SettingTemplates.class)))
	public ResponseEntity<Map<String, Map<String, Object>>> templates(@Parameter(hidden = true) Authentication sender) {
		return ResponseEntity.ok(
				grouped(settings.templates(ownersOf(sender)), SettingTemplate::key, SettingsController::templateOf));
	}

	/**
	 * Spring MVC reads a {@code @RequestBody} before the method security runs, so a sender without the permission could
	 * make core read it.
	 */
	@PatchMapping(path = PATH, consumes = { MediaType.APPLICATION_JSON_VALUE, MERGE_PATCH_JSON })
	@Operation(summary = "Change the settings",
			description = "The body has the form of a read and gives only the settings that change. The value null"
					+ " resets a setting to its default. The change is all or nothing. The response is the read of"
					+ " the settings after the change. A change gives the settings of 1 owner: installation settings,"
					+ " which need the permission rule installation admin, or settings of the current tenant, which"
					+ " need the permission rule tenant admin." + STORED_SENDER,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The changed settings, by setting group: 1 JSON object of at most " + MAX_BODY_BYTES
							+ " bytes.",
					content = { @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = SettingGroups.class)),
							@Content(mediaType = MERGE_PATCH_JSON,
									schema = @Schema(implementation = SettingGroups.class)) }))
	@ApiResponse(responseCode = "200", description = "The settings after the change, by setting group.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = SettingGroups.class)))
	@ApiResponse(responseCode = "400", description = "invalid-settings: a field is not a setting group, a setting group"
			+ " is not a JSON object, a setting key is unknown, or a value is not valid. The field errors names each one."
			+ " Also a new address for a kept secret without that secret, for example a new broker.host without"
			+ " broker.password; the field errors then names the secret setting."
			+ " bad-request: the body is not 1 JSON object of at most " + MAX_BODY_BYTES + " bytes. mixed-owners: the"
			+ " change has installation settings and tenant settings. Nothing changes.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, SettingErrors.class })))
	@ApiResponse(responseCode = "409", description = "settings-changed: another change of the same list setting, or of"
			+ " a secret or its address, was saved during this change. Nothing changes. Read the settings again and send"
			+ " the change again.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(implementation = ApiProblem.class)))
	public ResponseEntity<Map<String, Map<String, Object>>> change(@Parameter(hidden = true) InputStream body,
			@Parameter(hidden = true) Authentication sender) throws IOException {
		return ResponseEntity.ok(groupsOf(settings.change(changesOf(body), () -> ownersOf(sender))));
	}

	private Set<SettingOwner> ownersOf(Authentication sender) {
		Set<SettingOwner> owners = EnumSet.noneOf(SettingOwner.class);
		if (installationAdmin.check(sender)) {
			owners.add(SettingOwner.INSTALLATION);
		}
		if (tenantAdmin.check(sender)) {
			owners.add(SettingOwner.TENANT);
		}
		return owners;
	}

	@ExceptionHandler(InvalidSettingsException.class)
	ResponseEntity<ProblemDetail> invalidSettings(InvalidSettingsException refused) {
		ProblemDetail problem = SettingsError.INVALID_SETTINGS.problem();
		problem.setProperty(SettingsError.ERRORS_FIELD, refused.errors().stream()
				.map(error -> new ErrorField(error.key(), error.code())).toList());
		return ResponseEntity.badRequest().body(problem);
	}

	@ExceptionHandler(UnreadableChangeException.class)
	ResponseEntity<ProblemDetail> badRequest() {
		return ResponseEntity.badRequest().body(SettingsError.BAD_REQUEST.problem());
	}

	@ExceptionHandler(MixedOwnersException.class)
	ResponseEntity<ProblemDetail> mixedOwners() {
		return ResponseEntity.badRequest().body(SettingsError.MIXED_OWNERS.problem());
	}

	@ExceptionHandler(SettingsChangedException.class)
	ResponseEntity<ProblemDetail> settingsChanged() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(SettingsError.SETTINGS_CHANGED.problem());
	}

	private Map<String, Object> changesOf(InputStream body) throws IOException {
		byte[] json = new byte[MAX_BODY_BYTES + 1];
		try {
			int length = body.readNBytes(json, 0, json.length);
			if (length > MAX_BODY_BYTES) {
				throw new UnreadableChangeException();
			}
			Map<String, Object> changes = jsonMapper.readValue(json, 0, length, CHANGES);
			if (changes == null) {
				throw new UnreadableChangeException();
			}
			return changes;
		}
		catch (JacksonException ex) {
			throw new UnreadableChangeException();
		}
		finally {
			// A value of the body can be a credential.
			Arrays.fill(json, (byte) 0);
		}
	}

	private static Map<String, Map<String, Object>> groupsOf(List<SettingValue> values) {
		return grouped(values, SettingValue::key, SettingValue::value);
	}

	private static <T> Map<String, Map<String, Object>> grouped(List<T> items, Function<T, String> keyOf,
			Function<T, Object> valueOf) {
		Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
		for (T item : items) {
			String key = keyOf.apply(item);
			int dot = key.indexOf('.');
			groups.computeIfAbsent(key.substring(0, dot), group -> new LinkedHashMap<>())
				.put(key.substring(dot + 1), valueOf.apply(item));
		}
		return groups;
	}

	private static ListTemplate templateOf(SettingTemplate template) {
		return new ListTemplate(template.maxItems(), fieldsOf(template));
	}

	private static Map<String, FieldTemplate> fieldsOf(SettingTemplate template) {
		Map<String, FieldTemplate> fields = new LinkedHashMap<>();
		for (ItemField field : template.fields()) {
			fields.put(field.name(), new FieldTemplate(field.defaultValue(), field.example()));
		}
		return fields;
	}

	/**
	 * Never with the exception of the parser as its cause: its text can quote the body, and a value can be a
	 * credential.
	 */
	static final class UnreadableChangeException extends RuntimeException {

		UnreadableChangeException() {
			super("The body of the change of the settings is not 1 JSON object of at most " + MAX_BODY_BYTES
					+ " bytes.");
		}

	}

	record ListTemplate(@JsonProperty("max-items") Integer maxItems, Map<String, FieldTemplate> fields) {

	}

	record FieldTemplate(@JsonProperty("default") Object defaultValue, Object example) {

	}

	@Schema(name = "SettingError", description = "An incorrect setting group or setting key of a change.")
	record ErrorField(@Schema(description = "The setting group or the setting key.") String key,
			@Schema(description = "unknown-key, invalid-value, or the problem code that the rule of a feature gave.")
			String problem) {

	}

	@Schema(description = "The settings by setting group: each field is a setting group, and its value is 1 JSON"
			+ " object with the name and the value of each setting of the group.",
			additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	record SettingGroups() {

	}

	@Schema(description = "The templates of the list settings by setting group: each field is a setting group, and its"
			+ " value has 1 field for each list setting of the group. That value is 1 JSON object with max-items, the"
			+ " maximum number of items of the list or null when the list has no maximum, and fields, 1 JSON object"
			+ " with the default and the example of each field of an item.",
			additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	record SettingTemplates() {

	}

	@Schema(description = "The more field of the error invalid-settings.")
	record SettingErrors(@Schema(description = "Only in the error invalid-settings: each incorrect setting group or"
			+ " setting key of the change, with its problem.") List<ErrorField> errors) {

	}

}
