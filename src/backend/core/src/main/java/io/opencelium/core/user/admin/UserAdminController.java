package io.opencelium.core.user.admin;

import java.io.InputStream;
import java.util.List;
import java.util.TreeSet;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.authz.StoredTenantAdminOnly;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.ApiProblem;
import io.opencelium.core.config.LimitedBody;
import io.opencelium.core.user.store.ManagedUser;

/**
 * The endpoints of the management of the OpenCelium users by an admin. Each endpoint makes 1 call of
 * {@link UserAdminService}, which holds the rules, and changes the result into a response. Each endpoint of the class
 * needs the permission rule "tenant admin" with the stored sender: another sender gets the status code 403, and a sender
 * that the database does not hold any more gets the answer to a request without a valid token. So an endpoint that a
 * later change adds is not open to other users by mistake.
 * <p>
 * The list gives a JSON array without pages, with the user data of each OpenCelium user of the tenant. The make takes
 * the JSON body of {@link MakeCommand} and gives the status code 201, the user data of the new OpenCelium user and the
 * generated password in the field {@code password}, with the header {@code Cache-Control: no-store}. The password is in
 * no other response. The response of the make zeroes the password after Jackson wrote it: see {@link PasswordSerializer}.
 * The change takes the user ID in the path and the JSON body of {@link ChangeCommand}, and gives the status code 200
 * and the user data of the OpenCelium user with the new values.
 * <p>
 * The reset of a password takes the user ID in the path and no body. It gives the status code 200 and a body with the
 * generated password in the only field {@code password}, with the header {@code Cache-Control: no-store}. As in the
 * make, {@link PasswordSerializer} zeroes the password after Jackson wrote it. The reset of the TOTP data takes the user
 * ID in the path and gives the status code 204 without a body, also for an OpenCelium user without TOTP data. The
 * delete takes the user ID in the path, {@code me} for the sender, and the user ID of the new owner in the query
 * parameter {@value #NEW_OWNER}, and gives the status code 204 without a body.
 * <p>
 * The make and the change read their body themselves, and not as a request body of Spring MVC: Spring MVC reads such a
 * body before the method security examines the rule. Thus a sender without the permission gets its answer before core
 * reads a byte of the body, and core reads at most {@value #MAX_BODY_BYTES} bytes of it.
 * <p>
 * The class and its endpoint methods are not final: the method security of Spring Security wraps the controller in a
 * proxy that examines the rule before a method runs.
 */
@RestController
@StoredTenantAdminOnly
@Tag(name = "User management", description = "The management of the OpenCelium users of the tenant by an admin: the"
		+ " list, the make of a local OpenCelium user, the change of the email, the roles and the lock state, the"
		+ " reset of the password and of the TOTP data, and the delete. Each request needs the permission rule tenant"
		+ " admin with the stored sender: core reads the lock state and the roles of the sender from the database for"
		+ " each request.")
class UserAdminController {

	static final String PATH = ApiPath.PREFIX + "/users";

	/**
	 * The largest body of a make or of a change: a username of 100 characters, an email and a list of roles fit many
	 * times.
	 */
	static final int MAX_BODY_BYTES = 8 * 1024;

	/** The query parameter of the delete with the user ID of the new owner. */
	static final String NEW_OWNER = "newOwner";

	private static final String SENDER_NOT_STORED = " A sender that the database does not hold any more, for example"
			+ " because the OpenCelium user was deleted after its login, gets the answer to a request without a valid"
			+ " token: the status code 401 with the header WWW-Authenticate and no body. A sender that is locked, or"
			+ " that has no role ADMIN in the database, gets 403 with the error access-denied.";

	private static final String SENDER_READ_AGAIN = " Core reads the sender again directly before it keeps the"
			+ " OpenCelium user, so the same applies to a sender that is deleted, locked or without the role ADMIN when"
			+ " the body arrives.";

	private final UserAdminService users;

	private final UserDeleteService deletes;

	private final JsonMapper jsonMapper;

	UserAdminController(UserAdminService users, UserDeleteService deletes, JsonMapper jsonMapper) {
		this.users = users;
		this.deletes = deletes;
		this.jsonMapper = jsonMapper;
	}

	@GetMapping(PATH)
	@Operation(summary = "List the OpenCelium users",
			description = "A JSON array without pages: 1 item for each OpenCelium user of the tenant, also for a locked"
					+ " OpenCelium user. Each item has the user data: the user ID, the username, the email, the roles,"
					+ " the lock state, the TOTP state, the login strategy and the fingerprint of the icon. It has no"
					+ " password and no password hash. The order of the items is not part of the contract."
					+ SENDER_NOT_STORED)
	@ApiResponse(responseCode = "200", description = "The OpenCelium users of the tenant.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					array = @ArraySchema(schema = @Schema(implementation = UserItem.class))))
	List<UserItem> list() {
		return users.list().stream().map(UserItem::of).toList();
	}

	@PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Make an OpenCelium user",
			description = "Makes a local OpenCelium user with a generated password of 20 characters: the letters A to Z"
					+ " and a to z, and the digits. Core keeps only the hash of the password, so the response of the make"
					+ " shows the password 1 time, in the field password, and no other response shows it. The response"
					+ " has the header Cache-Control: no-store. Without the field roles, the OpenCelium user gets the"
					+ " role MEMBER. A username or an email that another OpenCelium user of the tenant has as its"
					+ " username or its email gets 409, and core makes no OpenCelium user. A body of more than "
					+ MAX_BODY_BYTES + " bytes gets 400." + SENDER_NOT_STORED + SENDER_READ_AGAIN,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The new OpenCelium user: the username, and as options the email and the roles.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = MakeCommand.class))))
	@ApiResponse(responseCode = "201", description = "The user data of the new OpenCelium user and its generated"
			+ " password. The response has the header Cache-Control: no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = MadeUserItem.class)))
	@ApiResponse(responseCode = "400", description = "invalid-user: a field of the body breaks a rule. The field errors"
			+ " names each such field with a problem code: missing-field for a username without a value,"
			+ " outside-limits, whitespace or control-character for a username, wrong-form for an email, and"
			+ " unknown-role for the field roles. bad-request: the body is not 1 JSON object of the fields of the"
			+ " OpenCelium user, or it is larger than " + MAX_BODY_BYTES + " bytes. Core makes no OpenCelium user.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, UserAdminError.Errors.class })))
	@ApiResponse(responseCode = "409", description = "username-taken: another OpenCelium user of the tenant has the"
			+ " username as its username, or as its email in any letter case. email-taken: another OpenCelium user of"
			+ " the tenant has the email as its email in any letter case, or as its username. Core makes no"
			+ " OpenCelium user.")
	ResponseEntity<?> make(@Parameter(hidden = true) InputStream body, @Parameter(hidden = true) Authentication sender) {
		MakeCommand command = commandOf(body);
		if (command == null) {
			return UserAdminError.BAD_REQUEST.response();
		}
		return switch (users.make(sender.getName(), command)) {
			case MakeResult.Made made -> ResponseEntity.status(HttpStatus.CREATED)
				.cacheControl(CacheControl.noStore())
				.body(MadeUserItem.of(made));
			case MakeResult.Invalid invalid -> UserAdminError.INVALID_USER.responseWithErrors(invalid.errors());
			case MakeResult.UsernameTaken _ -> UserAdminError.USERNAME_TAKEN.response();
			case MakeResult.EmailTaken _ -> UserAdminError.EMAIL_TAKEN.response();
		};
	}

	@PatchMapping(path = PATH + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Change an OpenCelium user",
			description = "Changes the email, the roles or the lock state of 1 OpenCelium user of the tenant. The body"
					+ " names only the fields that change: a field that it does not name keeps its value, and a body"
					+ " without a field that core reads changes nothing, so the response has the user data as they are."
					+ " The username never changes. The email null removes the email; core keeps an email in lower"
					+ " case. The roles replace the stored roles, except for an OpenCelium user without a password whose"
					+ " LDAP configuration or OIDC provider has role mapping: its login sets its roles from the groups of"
					+ " its person, so a change of its roles gets 409. A lock ends each session of the OpenCelium user,"
					+ " so that its refresh token gives no new tokens, also after an unlock; its session JWT stays valid"
					+ " until it expires, except for the requests of this endpoint group. A changed role applies to the"
					+ " session JWT of the OpenCelium user at its next refresh. The tenant always keeps 1 unlocked"
					+ " OpenCelium user with the role ADMIN, also when 2 changes come at the same time: core keeps no"
					+ " part of a change that breaks this rule, also when an admin changes itself. A change that core"
					+ " refuses changes nothing. Core writes 1 line at the level INFO to the application log for each"
					+ " change; it names the admin and the OpenCelium user by user ID and the changed fields, and it"
					+ " holds no username and no email. A body of more than " + MAX_BODY_BYTES + " bytes gets 400."
					+ SENDER_NOT_STORED + SENDER_READ_AGAIN,
			requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
					description = "The fields to change: the email, the roles and the lock state, each as an option.",
					content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
							schema = @Schema(implementation = ChangeCommand.class))))
	@ApiResponse(responseCode = "200", description = "The user data of the OpenCelium user with the new values.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = UserItem.class)))
	@ApiResponse(responseCode = "400", description = "invalid-user: a field of the body breaks a rule. The field errors"
			+ " names each such field with a problem code: wrong-form for an email, unknown-role for the field roles,"
			+ " and missing-field for the roles or the lock state with the value null. bad-request: the body is not 1"
			+ " JSON object, the lock state is not a JSON boolean, the email is not a text or null, the roles are not an"
			+ " array or null, or the body is larger than " + MAX_BODY_BYTES + " bytes. Core changes nothing.",
			content = @Content(mediaType = ApiDocs.PROBLEM_JSON,
					schema = @Schema(allOf = { ApiProblem.class, UserAdminError.Errors.class })))
	@ApiResponse(responseCode = "404", description = "user-not-found: the tenant has no OpenCelium user with the user"
			+ " ID, also when the text is no user ID. An OpenCelium user of another tenant is such a user.")
	@ApiResponse(responseCode = "409", description = "email-taken: another OpenCelium user of the tenant has the email as"
			+ " its email in any letter case, or as its username. mapped-roles: the roles of the body differ from the"
			+ " stored roles of an OpenCelium user without a password whose LDAP configuration or OIDC provider has role"
			+ " mapping, so that its next login sets its roles again; core changes nothing, and a change of the email or"
			+ " of the lock state, or roles that equal the stored roles in any order, stays possible. last-admin: the"
			+ " change would leave the tenant without an unlocked OpenCelium user with the role ADMIN, because it locks"
			+ " the last such user or removes its role ADMIN. Core undoes the change: the lock state and the roles come"
			+ " back. Only another change of the same OpenCelium user at the same time can keep its own values.")
	ResponseEntity<?> change(
			@Parameter(description = "The user ID of the OpenCelium user to change.") @PathVariable String id,
			@Parameter(hidden = true) InputStream body, @Parameter(hidden = true) Authentication sender) {
		ChangeCommand command = changeCommandOf(body);
		if (command == null) {
			return UserAdminError.BAD_REQUEST.response();
		}
		return switch (users.change(sender.getName(), id, command)) {
			case ChangeResult.Changed changed -> ResponseEntity.ok(UserItem.of(changed.user()));
			case ChangeResult.Invalid invalid -> UserAdminError.INVALID_USER.responseWithErrors(invalid.errors());
			case ChangeResult.NotFound _ -> UserAdminError.USER_NOT_FOUND.response();
			case ChangeResult.EmailTaken _ -> UserAdminError.EMAIL_TAKEN.response();
			case ChangeResult.RolesSetByLogin _ -> UserAdminError.MAPPED_ROLES.response();
			case ChangeResult.LastAdmin _ -> UserAdminError.LAST_ADMIN.response();
		};
	}

	@PostMapping(PATH + "/{id}/password-reset")
	@Operation(summary = "Reset the password of an OpenCelium user",
			description = "Replaces the password of a local OpenCelium user with a generated password of 20 characters:"
					+ " the letters A to Z and a to z, and the digits. A local OpenCelium user has a password in core and"
					+ " no link to an LDAP directory or to an IdP. Core keeps only the hash of the password, so the"
					+ " response shows the password 1 time, in the only field password, and no other response shows it."
					+ " The response has the header Cache-Control: no-store. The OpenCelium user logs in with the new"
					+ " password and no more with the old one. The reset ends the refresh of each session of the"
					+ " OpenCelium user: the refresh token of such a session gets the error session-ended. It also ends"
					+ " each open TOTP login: a TOTP challenge that the old password gave completes no login. The session"
					+ " JWT of the OpenCelium user stays valid until it expires. The reset changes no other"
					+ " field: the email, the roles, the lock state and the TOTP data stay, so a locked OpenCelium user"
					+ " stays locked, and a login of an OpenCelium user with TOTP on still gives a TOTP challenge. The"
					+ " request has no body. When the sessions do not end, the new password stays, the response is"
					+ " not successful and shows no password, and the admin resets the password again. Core writes 1"
					+ " line at the level INFO to the application log for each reset; it names the admin and the"
					+ " OpenCelium user by user ID, and it holds no username, no email and no password."
					+ SENDER_NOT_STORED)
	@ApiResponse(responseCode = "200", description = "The generated password of the OpenCelium user. The response has"
			+ " the header Cache-Control: no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = PasswordItem.class)))
	@ApiResponse(responseCode = "404", description = "user-not-found: the tenant has no OpenCelium user with the user"
			+ " ID, also when the text is no user ID. An OpenCelium user of another tenant is such a user. Core"
			+ " changes nothing.")
	@ApiResponse(responseCode = "409", description = "not-local-user: the OpenCelium user has a link to an LDAP"
			+ " directory or to an IdP, also with a password, or it has no password in core, so it logs in there. Core"
			+ " changes nothing and ends no session.")
	ResponseEntity<?> resetPassword(
			@Parameter(description = "The user ID of the OpenCelium user whose password is reset.") @PathVariable String id,
			@Parameter(hidden = true) Authentication sender) {
		return switch (users.resetPassword(sender.getName(), id)) {
			case PasswordResetResult.Reset reset -> ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.body(new PasswordItem(reset.password()));
			case PasswordResetResult.NotFound _ -> UserAdminError.USER_NOT_FOUND.response();
			case PasswordResetResult.NotLocalUser _ -> UserAdminError.NOT_LOCAL_USER.response();
		};
	}

	@DeleteMapping(PATH + "/{id}/totp")
	@Operation(summary = "Reset the TOTP data of an OpenCelium user",
			description = "Removes the TOTP data of an OpenCelium user: the data of TOTP on and the data of a TOTP setup"
					+ " that the OpenCelium user did not confirm. Core then deletes the secret of the TOTP secret and the"
					+ " secret of each recovery code of these data. The next local login of the OpenCelium user needs"
					+ " only the password, and the OpenCelium user can start a new TOTP setup. The reset changes no"
					+ " other field and ends no session. An OpenCelium user without TOTP data, also one with a link to an"
					+ " LDAP directory or to an IdP, gets the status code 204 and nothing changes. Core writes 1 line at"
					+ " the level INFO to the application log for each removal of TOTP data; it names the admin and the"
					+ " OpenCelium user by user ID, and it holds no username and no email. It writes no line when there"
					+ " were no TOTP data." + SENDER_NOT_STORED)
	@ApiResponse(responseCode = "204", description = "The OpenCelium user has no TOTP data any more: core removed them,"
			+ " or the OpenCelium user had none.")
	@ApiResponse(responseCode = "404", description = "user-not-found: the tenant has no OpenCelium user with the user"
			+ " ID, also when the text is no user ID. An OpenCelium user of another tenant is such a user. Core"
			+ " changes nothing.")
	ResponseEntity<?> resetTotp(
			@Parameter(description = "The user ID of the OpenCelium user whose TOTP data are reset.") @PathVariable String id,
			@Parameter(hidden = true) Authentication sender) {
		return users.resetTotp(sender.getName(), id) ? ResponseEntity.noContent().build()
				: UserAdminError.USER_NOT_FOUND.response();
	}

	@DeleteMapping(PATH + "/{id}")
	@Operation(summary = "Delete an OpenCelium user",
			description = "Deletes 1 OpenCelium user of the tenant and gives its invokers, connectors, global variables"
					+ " and workflows to a new owner. The"
					+ " new owner is the OpenCelium user of the query parameter " + NEW_OWNER + ", or the sender without"
					+ " it; a locked OpenCelium user can be the new owner. The path part me names the sender. Core deletes"
					+ " the user document with its LDAP link and its OIDC links, each session record, the TOTP secret and"
					+ " the recovery codes, and the icon. A refresh of a session of the deleted OpenCelium user gets 401,"
					+ " and a local login with its username fails as a login with an unknown username. The username and the"
					+ " email are free again. Core puts a delete mark on the user document first, which counts the"
					+ " OpenCelium user as locked, and then it asks the permission rule of the sender a second time, so that"
					+ " of 2 admins who delete each other at the same time only 1 delete succeeds: the other gets the"
					+ " answer to a sender that the database does not hold. A delete that the second ask refuses removes"
					+ " its mark and changes nothing. A delete that stops with an error leaves the user document with its"
					+ " mark, so that the OpenCelium user stays locked, and a second delete completes it. Core writes 1 line"
					+ " at the level INFO to the application log for each delete; it holds the usernames of the deleted"
					+ " OpenCelium user, of the new owner and of the sender." + SENDER_NOT_STORED)
	@ApiResponse(responseCode = "204", description = "The OpenCelium user is deleted.")
	@ApiResponse(responseCode = "400", description = "own-delete: the OpenCelium user of the path is the sender, also"
			+ " with the path part me. unknown-new-owner: the tenant has no OpenCelium user with the user ID of the query"
			+ " parameter " + NEW_OWNER + ", also when the text is no user ID or the user belongs to another tenant, or the"
			+ " new owner is the OpenCelium user to delete, or a delete of the new owner has started, so that it counts as"
			+ " deleted. Core changes nothing.")
	@ApiResponse(responseCode = "404", description = "user-not-found: the tenant has no OpenCelium user with the user"
			+ " ID, also when the text is no user ID. An OpenCelium user of another tenant is such a user. Core"
			+ " changes nothing.")
	ResponseEntity<?> delete(
			@Parameter(description = "The user ID of the OpenCelium user to delete, or me for the sender.")
			@PathVariable String id,
			@Parameter(description = "The user ID of the new owner of the invokers, the connectors, the global"
					+ " variables and the workflows of the deleted OpenCelium user. Without it, the sender is the new owner.")
			@RequestParam(name = NEW_OWNER, required = false) String newOwner,
			@Parameter(hidden = true) Authentication sender) {
		return switch (deletes.delete(sender.getName(), id, newOwner)) {
			case DeleteResult.Deleted _ -> ResponseEntity.noContent().build();
			case DeleteResult.NotFound _ -> UserAdminError.USER_NOT_FOUND.response();
			case DeleteResult.OwnDelete _ -> UserAdminError.OWN_DELETE.response();
			case DeleteResult.UnknownNewOwner _ -> UserAdminError.UNKNOWN_NEW_OWNER.response();
		};
	}

	/**
	 * @return the command that the body gives; {@code null} when the body is not 1 JSON object, or is larger than the
	 *         limit. The error text of the JSON reader can quote a value of the body, so nothing of it leaves here.
	 */
	private MakeCommand commandOf(InputStream body) {
		try {
			return jsonMapper.readValue(LimitedBody.of(body, MAX_BODY_BYTES), MakeCommand.class);
		}
		catch (JacksonException ex) {
			return null;
		}
	}

	/**
	 * @return the command that the body gives; {@code null} when the body is not 1 JSON object, when a field of the
	 *         command has the wrong JSON type, or when the body is larger than the limit. The error text of the JSON
	 *         reader can quote a value of the body, so nothing of it leaves here.
	 */
	private ChangeCommand changeCommandOf(InputStream body) {
		try {
			JsonNode object = jsonMapper.readTree(LimitedBody.of(body, MAX_BODY_BYTES));
			return object.isObject() ? ChangeCommand.of(object) : null;
		}
		catch (JacksonException ex) {
			return null;
		}
	}

	/**
	 * The JSON form of the user data. Each field is in the item, also a field with {@code null}.
	 *
	 * @param id            the user ID
	 * @param username      the username
	 * @param email         the email in lower case, or {@code null} without an email
	 * @param roles         the roles in alphabetical order; empty without a role
	 * @param locked        whether the OpenCelium user is locked
	 * @param totpOn        whether the OpenCelium user confirmed a TOTP setup
	 * @param loginStrategy {@code local}, {@code ldap} or {@code oidc}
	 * @param icon          the fingerprint of the icon, or {@code null} without an icon
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "UserItem", description = "The user data of an OpenCelium user. Each field is in the item, also a"
			+ " field with null.")
	record UserItem(@Schema(description = "The user ID.") String id,
			@Schema(description = "The username.") String username,
			@Schema(description = "The email in lower case, or null when the OpenCelium user has none.",
					types = { "string", "null" }) String email,
			@Schema(description = "The roles in alphabetical order: ADMIN and MEMBER. An empty array for an OpenCelium"
					+ " user without a role.") List<String> roles,
			@Schema(description = "True when the OpenCelium user is locked and cannot log in.") boolean locked,
			@Schema(description = "True when the OpenCelium user confirmed a TOTP setup. False without TOTP data and"
					+ " during a setup that is not confirmed.") boolean totpOn,
			@Schema(description = "The login strategy of the OpenCelium user: local for a password in core, ldap for a"
					+ " link to an LDAP account, oidc for a link to an account at an IdP.",
					allowableValues = { "local", "ldap", "oidc" }) String loginStrategy,
			@Schema(description = "The fingerprint of the icon of the OpenCelium user, or null without an icon. The icon"
					+ " endpoint gives the icon.", types = { "string", "null" }) String icon) {

		UserItem {
			roles = List.copyOf(roles);
		}

		static UserItem of(UserData data) {
			ManagedUser user = data.user();
			return new UserItem(user.id(), user.username(), user.email(), List.copyOf(new TreeSet<>(user.roles())),
					user.locked(), user.totpOn(), user.loginStrategy().code(), data.icon());
		}

		/** Without the username and the email: a username can be an email, and Spring writes a body to the log. */
		@Override
		public String toString() {
			return "UserItem[id=" + id + "]";
		}

	}

	/**
	 * The JSON form of the response of the make: the fields of {@link UserItem} and the generated password.
	 *
	 * @param password the generated password, which {@link PasswordSerializer} writes as a JSON text and then zeroes
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "MadeUserItem", description = "The user data of the new OpenCelium user and its generated password."
			+ " Each field is in the item, also a field with null.")
	record MadeUserItem(@Schema(description = "The user ID.") String id,
			@Schema(description = "The username.") String username,
			@Schema(description = "The email in lower case, or null when the OpenCelium user has none.",
					types = { "string", "null" }) String email,
			@Schema(description = "The roles in alphabetical order: ADMIN and MEMBER. An empty array for an OpenCelium"
					+ " user without a role.") List<String> roles,
			@Schema(description = "True when the OpenCelium user is locked and cannot log in.") boolean locked,
			@Schema(description = "True when the OpenCelium user confirmed a TOTP setup.") boolean totpOn,
			@Schema(description = "The login strategy of the OpenCelium user: local for a new OpenCelium user.",
					allowableValues = { "local", "ldap", "oidc" }) String loginStrategy,
			@Schema(description = "The fingerprint of the icon of the OpenCelium user, or null without an icon: always"
					+ " null for a new OpenCelium user.", types = { "string", "null" }) String icon,
			@Schema(description = "The generated password of 20 characters: the letters A to Z and a to z, and the"
					+ " digits. No other response shows it.", implementation = String.class)
			@JsonSerialize(using = PasswordSerializer.class) GeneratedPassword password) {

		MadeUserItem {
			roles = List.copyOf(roles);
		}

		static MadeUserItem of(MakeResult.Made made) {
			UserItem user = UserItem.of(made.user());
			return new MadeUserItem(user.id(), user.username(), user.email(), user.roles(), user.locked(), user.totpOn(),
					user.loginStrategy(), user.icon(), made.password());
		}

		/** Without the username, the email and the password: Spring writes a body to the log at the level DEBUG. */
		@Override
		public String toString() {
			return "MadeUserItem[id=" + id + "]";
		}

	}

	/**
	 * The JSON form of the response of the reset of a password: the generated password only.
	 *
	 * @param password the generated password, which {@link PasswordSerializer} writes as a JSON text and then zeroes
	 */
	@Schema(name = "PasswordItem", description = "The generated password of an OpenCelium user after the reset of its"
			+ " password.")
	record PasswordItem(@Schema(description = "The generated password of 20 characters: the letters A to Z and a to z,"
			+ " and the digits. No other response shows it.", implementation = String.class)
	@JsonSerialize(using = PasswordSerializer.class) GeneratedPassword password) {

		/** Without the password: Spring writes a body to the log at the level DEBUG. */
		@Override
		public String toString() {
			return "PasswordItem[****]";
		}

	}

	/**
	 * Writes the characters of a generated password as a JSON text without a {@link String} of the password, and then
	 * zeroes the characters, so that the response is the last use of the array. Jackson copies the characters into its
	 * own buffer and the servlet container copies them into the response, and core cannot zero those copies.
	 */
	static final class PasswordSerializer extends ValueSerializer<GeneratedPassword> {

		@Override
		public void serialize(GeneratedPassword password, JsonGenerator generator, SerializationContext context)
				throws JacksonException {
			try {
				generator.writeString(password.characters(), 0, password.characters().length);
			}
			finally {
				password.erase();
			}
		}

	}

}
