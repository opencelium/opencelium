package io.opencelium.execution.state;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.sqlite.SQLiteJDBCLoader;

/// The folder of the working file: the file, its side file and the native library of SQLite. Only the system user of the
/// process can open them.
final class WorkingFolder {

	private static final String NAME = "working-file";

	private static final String DATABASE = "runs.db";

	/// In the name of each file that SQLite puts on the disk for its native library.
	private static final String LIBRARY = "sqlitejdbc";

	private static final Set<PosixFilePermission> OF_OTHER_USERS = EnumSet.of(PosixFilePermission.GROUP_READ,
			PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
			PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE);

	private final Path folder;

	private WorkingFolder(Path folder) {
		this.folder = folder;
	}

	static WorkingFolder prepare(Path dataDirectory) throws IOException {
		Path folder = Files.createDirectories(dataDirectory.resolve(NAME));
		// The folder first: from then on, no other user can open a file in it.
		hideFromOtherUsers(folder);
		WorkingFolder prepared = new WorkingFolder(folder);
		for (Path file : prepared.files()) {
			hideFromOtherUsers(file);
		}
		return prepared;
	}

	/// Makes the file before SQLite does, because SQLite gives a new file, and then its side file, the access of each user.
	Path database() throws IOException {
		Path database = folder.resolve(DATABASE);
		if (!Files.exists(database)) {
			Files.createFile(database);
			hideFromOtherUsers(database);
		}
		return database;
	}

	/// The side files go first: SQLite would put their last writes into a new database.
	void deleteDatabase() throws IOException {
		for (Path file : files()) {
			String name = file.getFileName().toString();
			if (name.startsWith(DATABASE) && !name.equals(DATABASE)) {
				Files.delete(file);
			}
		}
		Files.delete(folder.resolve(DATABASE));
	}

	/// Of the disk that has the working file.
	long usableSpace() throws IOException {
		return Files.getFileStore(folder).getUsableSpace();
	}

	List<Path> libraries() throws IOException {
		return files().stream().filter(file -> file.getFileName().toString().contains(LIBRARY)).toList();
	}

	/// SQLite unpacks the library into the temporary directory of the host, and many containers permit no program there.
	void loadLibrary() throws IOException {
		System.setProperty("org.sqlite.tmpdir", folder.toString());
		try {
			SQLiteJDBCLoader.initialize();
		}
		catch (Exception failure) {
			throw new WorkingFileException("The native library of SQLite does not load from " + folder
					+ ". Permit programs in this directory, or give the folder of the library with org.sqlite.lib.path.",
					failure);
		}
		for (Path library : libraries()) {
			hideFromOtherUsers(library);
		}
	}

	/// A library that the system still holds stays until a later start.
	static void delete(List<Path> libraries) {
		libraries.stream().map(Path::toFile).forEach(File::delete);
	}

	private List<Path> files() throws IOException {
		try (Stream<Path> files = Files.list(folder)) {
			return files.toList();
		}
	}

	/// A file system without these permissions, as on Windows, has only the access rules of the data directory.
	private static void hideFromOtherUsers(Path path) throws IOException {
		PosixFileAttributeView view = Files.getFileAttributeView(path, PosixFileAttributeView.class);
		if (view != null) {
			Set<PosixFilePermission> permissions = view.readAttributes().permissions();
			if (permissions.removeAll(OF_OTHER_USERS)) {
				view.setPermissions(permissions);
			}
		}
	}

}
