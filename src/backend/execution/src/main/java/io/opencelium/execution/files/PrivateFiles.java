package io.opencelium.execution.files;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Set;

/// For the files and folders that only the system user of the process may open.
public final class PrivateFiles {

	private static final Set<PosixFilePermission> OF_OTHER_USERS = EnumSet.of(PosixFilePermission.GROUP_READ,
			PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
			PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE);

	private PrivateFiles() {
	}

	/// Gives `false` on a file system without these permissions, as on Windows: there, only the access rules of the data
	/// directory apply.
	public static boolean hideFromOtherUsers(Path path) throws IOException {
		PosixFileAttributeView view = Files.getFileAttributeView(path, PosixFileAttributeView.class);
		if (view == null) {
			return false;
		}
		Set<PosixFilePermission> permissions = view.readAttributes().permissions();
		if (permissions.removeAll(OF_OTHER_USERS)) {
			view.setPermissions(permissions);
		}
		return true;
	}

	/// Writes a new file and moves it over the old one in 1 step. `createTempFile` gives only the system user access, from
	/// the moment that the file exists.
	public static void replace(Path file, byte[] content) throws IOException {
		Path staged = Files.createTempFile(file.getParent(), file.getFileName().toString(), "");
		try {
			try (FileChannel channel = FileChannel.open(staged, StandardOpenOption.WRITE)) {
				ByteBuffer bytes = ByteBuffer.wrap(content);
				while (bytes.hasRemaining()) {
					channel.write(bytes);
				}
				// Before the move, else a power cut can leave an empty file.
				channel.force(true);
			}
			Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE);
		}
		finally {
			Files.deleteIfExists(staged);
		}
	}

}
