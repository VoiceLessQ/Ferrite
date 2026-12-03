package me.apika.apikaprobe.tools;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AtomicSaveTest {
	@Test
	void replacesTheFileAndLeavesNoTemp(@TempDir Path dir) throws IOException {
		boolean before = AtomicSave.on;
		AtomicSave.on = true;
		try {
			Path file = dir.resolve("thing.dat");
			CompoundTag first = new CompoundTag();
			first.putInt("v", 1);
			AtomicSave.write(first, file);
			CompoundTag second = new CompoundTag();
			second.putInt("v", 2);
			AtomicSave.write(second, file);
			assertEquals(second, NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()));
			assertFalse(Files.exists(dir.resolve("thing.dat.tmp")));
		} finally {
			AtomicSave.on = before;
		}
	}

	@Test
	void offWritesInPlace(@TempDir Path dir) throws IOException {
		boolean before = AtomicSave.on;
		AtomicSave.on = false;
		try {
			Path file = dir.resolve("thing.dat");
			CompoundTag tag = new CompoundTag();
			tag.putInt("v", 7);
			AtomicSave.write(tag, file);
			assertEquals(tag, NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()));
		} finally {
			AtomicSave.on = before;
		}
	}
}
