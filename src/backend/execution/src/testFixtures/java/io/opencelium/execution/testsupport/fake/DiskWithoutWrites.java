package io.opencelium.execution.testsupport.fake;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/// A disk that refuses writes of this JVM until the close, also a copy that the test itself makes. The operating system limits
/// the size of each file, so SQLite reports `SQLITE_IOERR_WRITE`. A disk without free space gives `SQLITE_FULL` instead.
public final class DiskWithoutWrites implements AutoCloseable {

	/// `RLIMIT_FSIZE`, which has the same number on Linux and on macOS.
	private static final int LARGEST_FILE_SIZE = 1;

	/// The limit of now, and then the highest limit that the process can set.
	private static final long BYTES_OF_THE_2_LIMITS = 2 * ValueLayout.JAVA_LONG.byteSize();

	private final long before;

	private DiskWithoutWrites(long before) {
		this.before = before;
	}

	public static DiskWithoutWrites refuseEachWrite() {
		return new DiskWithoutWrites(change(0));
	}

	/// As a nearly full disk: a small write works, and a large one does not.
	public static DiskWithoutWrites refuseFilesAbove(long bytes) {
		return new DiskWithoutWrites(change(bytes));
	}

	@Override
	public void close() {
		change(before);
	}

	/// Gives the limit from before the change.
	private static long change(long limit) {
		try (Arena memory = Arena.ofConfined()) {
			MemorySegment limits = memory.allocate(BYTES_OF_THE_2_LIMITS, ValueLayout.JAVA_LONG.byteAlignment());
			call("getrlimit", limits);
			long before = limits.get(ValueLayout.JAVA_LONG, 0);
			limits.set(ValueLayout.JAVA_LONG, 0, limit);
			call("setrlimit", limits);
			return before;
		}
	}

	private static void call(String function, MemorySegment limits) {
		Linker system = Linker.nativeLinker();
		int result;
		try {
			result = (int) system
				.downcallHandle(system.defaultLookup().findOrThrow(function),
						FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
				.invokeExact(LARGEST_FILE_SIZE, limits);
		}
		catch (Throwable failure) {
			throw new IllegalStateException("The call of " + function + " failed.", failure);
		}
		if (result != 0) {
			throw new IllegalStateException("The operating system refused " + function + ".");
		}
	}

}
