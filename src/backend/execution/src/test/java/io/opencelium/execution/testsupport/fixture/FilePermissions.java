package io.opencelium.execution.testsupport.fixture;

import java.nio.file.FileSystems;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

public final class FilePermissions {

	private FilePermissions() {
	}

	/// Skips the test on a file system without POSIX permissions, and for root, who can read each file.
	public static void assumeThatTheyApply() {
		assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
				&& !"root".equals(System.getProperty("user.name")), "needs POSIX permissions and a user that they apply to");
	}

}
