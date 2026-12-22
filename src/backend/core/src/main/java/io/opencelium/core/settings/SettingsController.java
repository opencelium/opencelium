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
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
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

/**
 * The settings API of the installation and of the current tenant. A read and a change give 1 field for each setting
 * group: the part of a setting key before its dot. Its value is 1 JSON object with the name and the value of each
 * setting of the group, for example {@code {"broker": {"port": 5672}}}; a setting without a value has {@code null}. A
 * change has the same form and gives only the settings that change; the value {@code null} resets a setting to its
 * default.
 * <p>
 * Each endpoint of the class needs 1 of the permission rules of the installation admin and of the tenant admin, so an
 * endpoint that a later change adds is not open to other users by mistake. The rule of the installation admin is for
 * the installation settings and the rule of the tenant admin is for the tenant settings: a read and the templates give
 * only the settings of the owners whose rule the OpenCelium user passes, and a change of a setting of another owner is
 * refused with the status code 403.
 * <p>
 * A setting can give the role {@code ADMIN} to a new login, so the 2 rules read the sender from the database for each
 * request. A sender that was locked or that lost the role {@code ADMIN} after its login gets 403, and a deleted sender
 * gets the answer to a request without a valid token, the status code 401. The checks of a change can take a long
 * time, so a change asks the 2 rules again directly before core keeps it.
 * <p>
 * A change reads its body itself, and not as a request body of Spring MVC: Spring MVC reads such a body before the
 * method security examines the rule. Thus a user without the permission gets 403 before core reads a byte of the
 * body, and core reads at most {@value #MAX_BODY_BYTES} bytes of it.
 * <p>
 * The class and its endpoint methods are not final: the method security of Spring Security wraps the controller in
 * a proxy that examines the rule before a method runs.
 */
@RestController
@InstallationOrTenantAdminOnly
@Tag(name = "Settings", description = "The runtime settings of the installation and of the current tenant, in setting"
		+ " groups. A setting group is the part of a setting key before its dot, for example broker for broker.port."
		+ " Each feature declares its own settings and their owner, so the OpenAPI document gives the bodies in a"
		+ " general form. The owner of a setting is the installation, which needs the permission rule installation"
		+ " admin, or the current tenant, which needs the permission rule tenant admin.")
class SettingsController {

	static final String PATH = ApiPath.PREFIX + "/settings";

	/**
	 * The path of the templates: the maximum number of items and 1 item of each list setting, in the setting groups of
	 * a read.
	 */
	static final String TEMPLATES_PATH = PATH + "/templates";

	/** The media type of a JSON merge patch, which a change also accepts. */
	static final String MERGE_PATCH_JSON = "application/merge-patch+json";

	/**
	 * The largest body of a change. It also limits the number of items of a list setting, whose definition has no
	 * fixed upper bound: a change with more items than the body holds gets {@code bad-request}.
	 */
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

	/**
	 * 1 template of each list setting, in the setting groups of a read: the maximum number of items of the list, or
	 * {@code null} when the list has no maximum, and 1 item of the list. Each field of the item is 1 JSON object with
	 * the default and the example of the field, for example {@code {"ldap": {"directories": {"max-items": 5,
	 * "fields": {"plain-ldap": {"default": false, "example": false}}}}}}. The fields of the item are in their own
	 * object, so that no field name can clash with {@code max-items}. A setting that is not a list setting, a setting
	 * group without a list setting, and a setting of an owner whose rule the OpenCelium user does not pass, is not in
	 * the response.
	 */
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
	 * @param body   the body of the request, which the method reads only after the method security passed the rules
	 * @param sender the login of the request
	 * @throws AccessDeniedException      when the change has a setting of an owner whose rule the sender does not pass;
	 *                                    the access-denied handler of the security chain writes the response, and
	 *                                    nothing changes
	 * @throws MixedOwnersException       when the change has settings of the installation and settings of the tenant;
	 *                                    nothing changes
	 * @throws InvalidSettingsException   when a field is not a setting group, a setting group is not a JSON object, a
	 *                                    setting key is unknown or a value is not valid; nothing changes
	 * @throws UnreadableChangeException when the body is not 1 JSON object or is too long; nothing changes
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
			+ " bad-request: the body is not 1 JSON object of at most " + MAX_BODY_BYTES + " bytes. mixed-owners: the"
			+ " change has installation settings and tenant settings. Nothing changes.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, SettingErrors.class })))
	public ResponseEntity<Map<String, Map<String, Object>>> change(@Parameter(hidden = true) InputStream body,
			@Parameter(hidden = true) Authentication sender) throws IOException {
		return ResponseEntity.ok(groupsOf(settings.change(changesOf(body), () -> ownersOf(sender))));
	}

	/**
	 * The owners whose settings the sender may read and change: the installation for the rule of the installation
	 * admin, and the current tenant for the rule of the tenant admin. The access control of {@code core.authz}
	 * examines each rule.
	 */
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

	/**
	 * The map of a change: 1 JSON object of at most {@value #MAX_BODY_BYTES} bytes. The bytes of the body are zeroed
	 * after the parse, because a value of a change can be a credential.
	 */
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
			Arrays.fill(json, (byte) 0);
		}
	}

	/**
	 * Each setting in the object of its setting group, in the order of the setting keys. A setting without a value
	 * keeps its field with {@code null}, so that a read shows each setting that a change can give.
	 */
	private static Map<String, Map<String, Object>> groupsOf(List<SettingValue> values) {
		return grouped(values, SettingValue::key, SettingValue::value);
	}

	/**
	 * Each item in the object of the setting group of its setting key, under the name of the setting, in the order of
	 * the items.
	 *
	 * @param keyOf   the setting key of an item, with exactly 1 dot
	 * @param valueOf the value of the setting in the response
	 */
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

	/** The template of a list setting in the response: its maximum number of items and its fields. */
	private static ListTemplate templateOf(SettingTemplate template) {
		return new ListTemplate(template.maxItems(), fieldsOf(template));
	}

	/** The fields of the template of a list setting, by the name of the field, in the order of the fields. */
	private static Map<String, FieldTemplate> fieldsOf(SettingTemplate template) {
		Map<String, FieldTemplate> fields = new LinkedHashMap<>();
		for (ItemField field : template.fields()) {
			fields.put(field.name(), new FieldTemplate(field.defaultValue(), field.example()));
		}
		return fields;
	}

	/**
	 * A body of a change that is not JSON, that is JSON but not 1 object (for example an array), or that is longer
	 * than {@value #MAX_BODY_BYTES} bytes. The message names no part of the body.
	 */
	static final class UnreadableChangeException extends RuntimeException {

		UnreadableChangeException() {
			super("The body of the change of the settings is not 1 JSON object of at most " + MAX_BODY_BYTES
					+ " bytes.");
		}

	}

	/**
	 * @param maxItems the maximum number of items of the list, or {@code null} when the list has no maximum
	 * @param fields   the fields of 1 item, by the name of the field, in the order of the fields
	 */
	record ListTemplate(@JsonProperty("max-items") Integer maxItems, Map<String, FieldTemplate> fields) {

	}

	/**
	 * @param defaultValue the default of the field, or {@code null} when the field has none
	 * @param example      a valid value that shows the form of the field, or {@code null} for a secret field
	 */
	record FieldTemplate(@JsonProperty("default") Object defaultValue, Object example) {

	}

	/**
	 * @param key     an incorrect setting group or setting key of the change
	 * @param problem {@code unknown-key}, {@code invalid-value}, or the problem code that the rule of a feature gave
	 */
	@Schema(name = "SettingError", description = "An incorrect setting group or setting key of a change.")
	record ErrorField(@Schema(description = "The setting group or the setting key.") String key,
			@Schema(description = "unknown-key, invalid-value, or the problem code that the rule of a feature gave.")
			String problem) {

	}

	/**
	 * The form of the body of a read and of a change in the OpenAPI document; no endpoint returns this type. Each field
	 * is a setting group, and its value is 1 JSON object of its settings.
	 */
	@Schema(description = "The settings by setting group: each field is a setting group, and its value is 1 JSON"
			+ " object with the name and the value of each setting of the group.",
			additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	record SettingGroups() {

	}

	/**
	 * The form of the body of the templates in the OpenAPI document; no endpoint returns this type. Each field is a
	 * setting group, and its value has 1 template for each list setting of the group.
	 */
	@Schema(description = "The templates of the list settings by setting group: each field is a setting group, and its"
			+ " value has 1 field for each list setting of the group. That value is 1 JSON object with max-items, the"
			+ " maximum number of items of the list or null when the list has no maximum, and fields, 1 JSON object"
			+ " with the default and the example of each field of an item.",
			additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
	record SettingTemplates() {

	}

	/**
	 * The field of the error {@code invalid-settings} in the OpenAPI document; no endpoint returns this type.
	 *
	 * @param errors each incorrect setting group or setting key
	 */
	@Schema(description = "The more field of the error invalid-settings.")
	record SettingErrors(@Schema(description = "Only in the error invalid-settings: each incorrect setting group or"
			+ " setting key of the change, with its problem.") List<ErrorField> errors) {

	}

}
