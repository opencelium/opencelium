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

		@Override
		public String toString() {
			// Spring writes a response body to the log at the level DEBUG, and a username can be an email.
			return "ShortUserItem[id=" + id + "]";
		}

	}

}
