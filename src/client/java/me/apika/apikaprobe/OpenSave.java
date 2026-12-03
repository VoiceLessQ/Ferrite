package me.apika.apikaprobe;

import net.minecraft.util.Util;

import java.util.concurrent.CompletableFuture;

/** -Dferrite.openSave=queued: the level.dat writes at world open run behind, in order. */
public final class OpenSave {
	private OpenSave() {}

	public static final boolean QUEUED = "queued".equals(System.getProperty("ferrite.openSave", "vanilla"));

	private static boolean deferNext = false;
	private static CompletableFuture<Void> pending = CompletableFuture.completedFuture(null);

	public static synchronized void deferNextWrite() {
		if (QUEUED) deferNext = true;
	}

	/** Runs a level.dat write: behind when one was asked for, otherwise after every pending one. */
	public static void write(Runnable write) {
		CompletableFuture<Void> before;
		synchronized (OpenSave.class) {
			if (deferNext) {
				deferNext = false;
				pending = pending.thenRunAsync(write, Util.ioPool());
				return;
			}
			before = pending;
		}
		before.join();
		write.run();
	}
}
