package me.apika.apikaprobe.monitor;

/** How many player-view chunks are kept in execution at once (vanilla 4). 0 leaves vanilla alone. */
public final class TicketThrottleProbe {
	private TicketThrottleProbe() {}

	public static volatile int limit = Integer.getInteger("ferrite.ticketThrottle", 16);
}
