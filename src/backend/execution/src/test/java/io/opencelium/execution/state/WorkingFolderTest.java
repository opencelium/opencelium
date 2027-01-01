package io.opencelium.execution.state;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A process loads the native library only 1 time, so a test of the library loads the classes again in a new class loader.
@Timeout(60)
class WorkingFolderTest {

	private static final ThreadFactory THREADS = Thread.ofPlatform().daemon().factory();

	private static final String NAME_OF_THE_LIBRARY = "sqlitejdbc";

	/// SQLite looks for its library for this processor, and the jar has none for it.
	private static final String PROCESSOR = "org.sqlite.osinfo.architecture";

	@TempDir
	private Path dataDirectory;

	@Test
	void openGivesOnlyTheSystemUserAccessWhenTheDataDirectoryIsNew() throws Exception {
		try (WorkingFile file = WorkingFile.open(dataDirectory, THREADS)) {
			file.saveRun("4f9a0c27", "acme", new byte[] { 1, 2, 3 });

			assertOnlyTheSystemUserHasAccess();
		}
	}

	@Test
	void openTakesTheAccessOfTheOtherUsersAwayWhenTheFolderAndItsFilesExist() throws Exception {
		WorkingFile.open(dataDirectory, THREADS).close();
		for (Path path : DataDirectoryFiles.below(dataDirectory)) {
			Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxrwxrwx"));
		}

		try (WorkingFile file = WorkingFile.open(dataDirectory, THREADS)) {
			file.saveRun("4f9a0c27", "acme", new byte[] { 1, 2, 3 });

			assertOnlyTheSystemUserHasAccess();
		}
	}

	/// Many containers permit no program in the temporary directory.
	@Test
	void openPutsTheNativeLibraryIntoTheFolderWhenTheProcessLoadsIt() throws Exception {
		Path temporary = Path.of(System.getProperty("java.io.tmpdir"));
		List<String> before = librariesIn(temporary);

		openWithANewLibrary(() -> {
			List<Path> libraries = librariesBelowTheDataDirectory();
			assertFalse(libraries.isEmpty(), "the native library is in the data directory");
			libraries.forEach(library -> assertNotEquals(dataDirectory, library.getParent(), "the folder of the library"));
			assertEquals(before, librariesIn(temporary), "the native libraries in the temporary directory");
			assertOnlyTheSystemUserHasAccess();
		});
	}

	/// The library of the first class loader stays on the disk, as after a crash, because the JVM did not end.
	@Test
	void openDeletesTheNativeLibraryOfAnEarlierProcessWhenThatProcessCrashed() throws Exception {
		List<Path> ofTheCrash = new ArrayList<>();
		openWithANewLibrary(() -> ofTheCrash.addAll(librariesBelowTheDataDirectory()));
		assertFalse(ofTheCrash.isEmpty(), "the native library of the earlier process");

		openWithANewLibrary(() -> {
			List<Path> libraries = librariesBelowTheDataDirectory();
			assertFalse(libraries.isEmpty(), "the native library of this process");
			assertEquals(List.of(), libraries.stream().filter(ofTheCrash::contains).toList(),
					"the files of the earlier process");
		});
	}

	/// An operator can put the library into another directory with this option of SQLite.
	@Test
	void openFailsWithTheNameOfTheOptionWhenTheNativeLibraryDoesNotLoad() {
		String before = System.getProperty(PROCESSOR);
		System.setProperty(PROCESSOR, "none");
		try {
			Throwable failure = assertThrows(InvocationTargetException.class, () -> openWithANewLibrary(() -> {
			})).getCause();

			assertEquals(WorkingFileException.class.getName(), failure.getClass().getName());
			assertTrue(failure.getMessage().contains("org.sqlite.lib.path"), failure.getMessage());
			assertTrue(failure.getMessage().contains(dataDirectory.toString()), failure.getMessage());
		}
		finally {
			if (before == null) {
				System.clearProperty(PROCESSOR);
			}
			else {
				System.setProperty(PROCESSOR, before);
			}
		}
	}

	private void assertOnlyTheSystemUserHasAccess() throws IOException {
		List<Path> paths = DataDirectoryFiles.below(dataDirectory);
		assertFalse(paths.isEmpty(), "the folder and its files");
		for (Path path : paths) {
			Set<PosixFilePermission> ofOtherUsers = EnumSet.copyOf(PosixFilePermissions.fromString("---rwxrwx"));
			ofOtherUsers.retainAll(Files.getPosixFilePermissions(path));
			assertEquals(Set.of(), ofOtherUsers, "the access of other users to " + path);
		}
	}

	private List<Path> librariesBelowTheDataDirectory() {
		return DataDirectoryFiles.below(dataDirectory)
			.stream()
			.filter(path -> path.getFileName().toString().contains(NAME_OF_THE_LIBRARY))
			.toList();
	}

	private static List<String> librariesIn(Path directory) throws IOException {
		try (var files = Files.list(directory)) {
			return files.map(file -> file.getFileName().toString())
				.filter(name -> name.contains(NAME_OF_THE_LIBRARY))
				.sorted()
				.toList();
		}
	}

	/// Opens the working file as a process does that loads the native library for the first time, and closes it after the work.
	private void openWithANewLibrary(Work whileItIsOpen) throws Exception {
		List<URL> classPath = new ArrayList<>();
		for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
			classPath.add(Path.of(entry).toUri().toURL());
		}
		Thread thread = Thread.currentThread();
		ClassLoader ofTheOtherTests = thread.getContextClassLoader();
		try (URLClassLoader ofTheProcess = new URLClassLoader(classPath.toArray(URL[]::new),
				ClassLoader.getPlatformClassLoader())) {
			thread.setContextClassLoader(ofTheProcess);
			try (AutoCloseable _ = (AutoCloseable) ofTheProcess.loadClass(WorkingFile.class.getName())
				.getMethod("open", Path.class, ThreadFactory.class)
				.invoke(null, dataDirectory, THREADS)) {
				whileItIsOpen.run();
			}
		}
		finally {
			thread.setContextClassLoader(ofTheOtherTests);
		}
	}

	private interface Work {

		void run() throws Exception;

	}

}
