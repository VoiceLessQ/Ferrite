package me.apika.apikaprobe.bridge;

/** The one log line a feature writes when it turns itself off; the caller clears its own flag. */
public final class FailSafe {
	private FailSafe() {}

	public static void report(String feature, String reason) {
		Ferrite.LOGGER.error(
				"[ferrite] {} is off for the rest of this session: {}. Vanilla handles it from here. Please report this log.",
				feature, reason);
	}
}
