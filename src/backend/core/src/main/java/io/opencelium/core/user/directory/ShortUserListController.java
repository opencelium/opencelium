package io.opencelium.core.user.directory;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.config.ApiPath;

/**
 * The endpoint of the short user list. It makes 1 call of {@link ShortUserListService} and changes the result into the
 * body. A session JWT is sufficient: an OpenCelium user without a role reads the list too, and a request without a
 * session JWT gets the status code 401 from the security filter chain.
 * <p>
 * The list is a JSON array without pages. Each item has the fields {@code id}, {@code username} and {@code icon}, the
 * names that the read of the current OpenCelium user gives to the same data, and the field {@code icon} is in the item
 * also when it is {@code null}.
 */
@RestController
@Tag(name = "User directory", description = "The short user list: the user ID, the username and the icon fingerprint"
		+ " of each OpenCelium user of the tenant, for the screens where an OpenCelium user picks another one, for"
		+ " example to share a resource.")
final class ShortUserListController {

	private static final String PATH = ApiPath.PREFIX + "/users/short-list";

	private final ShortUserListService shortList;

	ShortUserListController(ShortUserListService shortList) {
		this.shortList = shortList;
	}

	@GetMapping(PATH)
	@Operation(summary = "Read the short user list",
			description = "A JSON array without pages: 1 item for each OpenCelium user"
					+ " of the tenant, also for a locked OpenCelium user. Each item has the user ID, the username and"
					+ " the fingerprint of the icon, and no other field of the OpenCelium user. Each OpenCelium user"
					+ " with a session JWT reads the list, also an OpenCelium user without a role.")
	@ApiResponse(responseCode = "200", description = "The short user list.")
	List<ShortUserItem> shortList() {
		return shortList.list().stream().map(ShortUserItem::of).toList();
	}

	/**
	 * @param id       the user ID
	 * @param username the username
	 * @param icon     the fingerprint of the icon of the OpenCelium user, or {@code null} without an icon; the item
	 *                 holds the field in both cases
	 */
	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "ShortUserItem", description = "An OpenCelium user of the short user list. Each field is in the"
			+ " item, also a field with null.")
	record ShortUserItem(@Schema(description = "The user ID.") String id,
			@Schema(description = "The username.") String username,
			@Schema(description = "The fingerprint of the icon of the OpenCelium user, or null without an icon. The"
					+ " icon endpoint gives the icon.", types = { "string", "null" }) String icon) {

		static ShortUserItem of(ShortUser user) {
			return new ShortUserItem(user.id(), user.username(), user.icon());
		}

		/** Without the username: Spring writes the body to the log, and a username can be an email. */
		@Override
		public String toString() {
			return "ShortUserItem[id=" + id + "]";
		}

	}

}
