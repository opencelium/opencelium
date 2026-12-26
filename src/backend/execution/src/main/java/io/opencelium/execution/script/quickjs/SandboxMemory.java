package io.opencelium.execution.script.quickjs;

import run.endive.runtime.ByteArrayMemory;
import run.endive.runtime.Instance;
import run.endive.runtime.Memory;
import run.endive.wasm.types.DataSegment;
import run.endive.wasm.types.MemoryLimits;

/**
 * The memory of 1 sandbox, which tells when the sandbox does not get more memory. QuickJS shows a missing memory with an
 * error that the code of a script can make too, so only the refusal outside the sandbox is a reliable sign.
 * <p>
 * The memory of the library holds the bytes and examines each address. It is a final class that does not tell a refusal,
 * so this class gives it each call. The sandbox reads and writes its memory all the time: each method has only this 1 call,
 * so that the JVM can remove it.
 */
final class SandboxMemory implements Memory {

	private final ByteArrayMemory memory;

	private final Runnable refusal;

	/** @param refusal runs each time when the sandbox does not get the memory that it asks for */
	SandboxMemory(MemoryLimits limits, Runnable refusal) {
		this.memory = new ByteArrayMemory(limits);
		this.refusal = refusal;
	}

	@Override
	public int grow(int pages) {
		int pagesBefore = memory.grow(pages);
		if (pagesBefore < 0) {
			refusal.run();
		}
		return pagesBefore;
	}

	@Override
	public int pages() {
		return memory.pages();
	}

	@Override
	public int initialPages() {
		return memory.initialPages();
	}

	@Override
	public int maximumPages() {
		return memory.maximumPages();
	}

	@Override
	public boolean shared() {
		return memory.shared();
	}

	@Override
	@SuppressWarnings("removal")
	public Object lock(int address) {
		return memory.lock(address);
	}

	@Override
	@SuppressWarnings("removal")
	public int waitOn(int address, int expected, long timeout) {
		return memory.waitOn(address, expected, timeout);
	}

	@Override
	@SuppressWarnings("removal")
	public int waitOn(int address, long expected, long timeout) {
		return memory.waitOn(address, expected, timeout);
	}

	@Override
	@SuppressWarnings("removal")
	public int notify(int address, int maxThreads) {
		return memory.notify(address, maxThreads);
	}

	@Override
	public void initialize(Instance instance, DataSegment[] segments) {
		memory.initialize(instance, segments);
	}

	@Override
	public void initialize(Instance instance, DataSegment[] segments, int memoryIndex) {
		memory.initialize(instance, segments, memoryIndex);
	}

	@Override
	public void initPassiveSegment(int segment, int target, int offset, int size) {
		memory.initPassiveSegment(segment, target, offset, size);
	}

	@Override
	public void drop(int segment) {
		memory.drop(segment);
	}

	@Override
	public byte read(int address) {
		return memory.read(address);
	}

	@Override
	public byte[] readBytes(int address, int length) {
		return memory.readBytes(address, length);
	}

	@Override
	public short readShort(int address) {
		return memory.readShort(address);
	}

	@Override
	public long readU16(int address) {
		return memory.readU16(address);
	}

	@Override
	public int readInt(int address) {
		return memory.readInt(address);
	}

	@Override
	public long readLong(int address) {
		return memory.readLong(address);
	}

	@Override
	public long readF32(int address) {
		return memory.readF32(address);
	}

	@Override
	public float readFloat(int address) {
		return memory.readFloat(address);
	}

	@Override
	public long readF64(int address) {
		return memory.readF64(address);
	}

	@Override
	public double readDouble(int address) {
		return memory.readDouble(address);
	}

	@Override
	public void write(int address, byte[] data, int offset, int size) {
		memory.write(address, data, offset, size);
	}

	@Override
	public void writeByte(int address, byte data) {
		memory.writeByte(address, data);
	}

	@Override
	public void writeShort(int address, short data) {
		memory.writeShort(address, data);
	}

	@Override
	public void writeI32(int address, int data) {
		memory.writeI32(address, data);
	}

	@Override
	public void writeLong(int address, long data) {
		memory.writeLong(address, data);
	}

	@Override
	public void writeF32(int address, float data) {
		memory.writeF32(address, data);
	}

	@Override
	public void writeF64(int address, double data) {
		memory.writeF64(address, data);
	}

	@Override
	public void zero() {
		memory.zero();
	}

	@Override
	public void fill(byte value, int from, int to) {
		memory.fill(value, from, to);
	}

	/** The default of the interface makes a copy outside the sandbox. */
	@Override
	public void copy(int target, int source, int size) {
		memory.copy(target, source, size);
	}

}
