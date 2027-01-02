package io.opencelium.startup.setup.files;

import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Objects;
import java.util.Set;

public record PlannedFile(Path path, String content, Set<PosixFilePermission> permissions) {

	public static final Set<PosixFilePermission> OWNER_ONLY = Set.copyOf(PosixFilePermissions.fromString("rw-------"));

	/** For application.yml: the user of the service must read what root wrote. */
	public static final Set<PosixFilePermission> GROUP_READABLE = Set.copyOf(
			PosixFilePermissions.fromString("rw-r-----"));

	public PlannedFile {
		Objects.requireNonNull(path, "path");
		Objects.requireNonNull(content, "content");
		permissions = Set.copyOf(permissions);
	}

	public static PlannedFile ownerOnly(Path path, String content) {
		return new PlannedFile(path, content, OWNER_ONLY);
	}

	public static PlannedFile groupReadable(Path path, String content) {
		return new PlannedFile(path, content, GROUP_READABLE);
	}

	/** Without the content: an env file can hold a secret, and {@link Record#toString()} would print it. */
	@Override
	public String toString() {
		return "PlannedFile[" + path + ", " + PosixFilePermissions.toString(permissions) + ", " + content.length()
				+ " characters]";
	}

}
